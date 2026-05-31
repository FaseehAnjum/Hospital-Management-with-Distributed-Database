# DHMS-Uni — Progress, Remaining Work, and Acceptance Tests

> Distributed Hospital Management System — University ADBMS Project
> Snapshot as of: end of Milestone 6 (deadlock prevention complete)

This document is the single source of truth for what is built, what is still
to build, and exactly what to demonstrate to satisfy each of the six
evaluation criteria from `PROJECT_PLAN.md`.

---

## 1. The six evaluation criteria (the contract)

| # | Criterion                                | Status      | Implemented by  |
|---|------------------------------------------|-------------|-----------------|
| 1 | Distributed data fragmentation (horizontal) | DONE     | M1 + M2 + M4    |
| 2 | Concurrency control (row lock + isolation)  | DONE     | M5              |
| 3 | Deadlock prevention or detection            | DONE     | M6              |
| 4 | Atomic distributed transactions (2PC)       | DONE     | M7              |
| 5 | Fault tolerance (replica / failover)        | DONE     | M8              |
| 6 | Working UI + DB walkthrough                 | DONE     | M3 + M9         |

**ALL SIX CRITERIA SATISFIED.** Manual verification steps live in
`dhms-uni/TEST_CASES.md`.

---

## 2. Completed milestones (M0 – M9)

### M0 — Scaffold

- `dhms-uni/` folder layout per the contract.
- `docker-compose.uni.yml` runs 3 Postgres 16 containers
  (`dhms-pg1`, `dhms-pg2`, `dhms-pg3`) on ports 5432 / 5433 / 5434,
  each with `postgres_fdw` available.
- `cluster.yml` declares node IDs, branch IDs, and peer hosts.
- Spring Boot backend skeleton (Java 21, Maven), built into a single
  fat-jar at `backend/target/dhms-uni-backend.jar`.
- Vite + React 18 + Tailwind frontend skeleton with 5 page routes.
- PowerShell helper `scripts/dev-up.ps1` (start cluster, wait healthy).

### M1 — Horizontal fragmentation schema

- `db/uni/01_schema.sql` defines the canonical schema applied identically
  on every node: `branches`, `medicines`, `patients`, `pharmacy_inventory`,
  `audit_log`, `bills`, `bill_items`.
- Fragmentation invariant: each node only stores rows whose `branch_id`
  matches its `dhms.node.branch-id`. Enforced by:
  - `CHECK (branch_id = current_setting('dhms.node.branch_id')::int)` on
    every fragmented table.
  - Per-container env var `DHMS_BRANCH_ID` baked into `postgresql.conf`
    via `db/uni/02_node_setup.sql`.

### M2 — postgres_fdw and global views

- `db/uni/03_fdw.sql`:
  - Each node `CREATE EXTENSION postgres_fdw`, creates a server entry
    for the other two nodes, and imports their `patients`,
    `pharmacy_inventory`, `bills` tables as foreign tables.
- `db/uni/04_global_views.sql`:
  - `global_patients` = local `patients` `UNION ALL` foreign patients on
    pg2 + pg3.
  - `global_inventory`, `global_bills` defined symmetrically.
- Verified: from `dhms-pg1`, `SELECT count(*) FROM global_patients`
  returns rows from all 3 branches.

### M3 — Backend modules + auth + 5 pages

- Backend modules: `auth`, `branch`, `patient`, `inventory`, `billing`,
  `cluster`. Each is a self-contained package with controller +
  service + repository.
- `SecurityConfig` (HTTP Basic, BCrypt, in-memory user store):
  - `admin / admin123` (ADMIN + CASHIER)
  - `cashier / cashier123` (CASHIER)
- Spring profiles `node1` / `node2` / `node3` pick the right
  branch ID and DB URL.
- Frontend pages:
  - `Login` — Basic-auth credentials stashed in `localStorage`.
  - `Dashboard` — counts per local table.
  - `Patients` — list (uses `global_patients` view), create.
  - `Pharmacy` — inventory table (now with Sell / Stress / Transfer /
    Deadlock-stress panels — see M5 + M6).
  - `Cluster` — `/api/cluster/health` and per-node row counts.

### M4 — Seed data + Patients page wiring

- `db/uni/05_seed.sql`: 5 medicines per branch, 5 patients per branch,
  initial stocks on `pharmacy_inventory`.
- Idempotent — re-running `scripts/seed-all.ps1` does not duplicate rows.
- Patients page renders rows from `global_patients`.
- `db/demo/01_fragmentation.sql` is the SQL walkthrough that shows
  fragmentation + FDW + global view from one shell.

### M5 — Concurrency control (criterion #2)

- `InventoryService.sell()`:
  - `@Transactional(propagation=REQUIRES_NEW, isolation=READ_COMMITTED)`.
  - `SELECT stock ... FOR UPDATE` on the target row.
  - Application checks `stock >= quantity`, otherwise throws
    `InsufficientStockException` (HTTP 409).
  - `UPDATE pharmacy_inventory SET stock = stock - ?` and audit row,
    all in the same transaction.
- Database safety net: `CHECK (stock >= 0)` on `pharmacy_inventory`.
- `stress-test` endpoint (`POST /api/inventory/stress-test`) fires N
  parallel sells through the AOP-proxied `self.sell()` so each gets its
  own transaction.
- `db/demo/02_concurrency.sql`: two-session psql walkthrough of the row
  lock and the CHECK constraint backstop.
- Bug found and fixed mid-milestone: `stressTest()` was calling
  `this.sell(...)` and bypassing Spring's transaction proxy, so the
  `@Transactional` was silently ignored. Replaced with `@Lazy` self
  injection (`self.sell(...)`).

**Acceptance check that PASSED at end of M5**
```
attempts=500  parallelism=64  initial stock=100
=> successes=100  rejections=400  errors=0  final stock=0  (duration ~2.2 s)
```
No row ever went below 0 across all 3 nodes.

### M6 — Deadlock prevention (criterion #3)

- New endpoint `POST /api/inventory/local-transfer`:
  - Moves stock between two medicine rows on this branch.
  - Always locks the rows in canonical `medicine_id ASC` order
    regardless of caller direction → wait-for graph cannot cycle.
- New endpoint `POST /api/inventory/deadlock-stress`:
  - N parallel transfers between rows A and B, each task picks A→B or
    B→A at random.
  - Counts `deadlocks` (SQLSTATE 40P01) separately from
    `insufficient-stock` rejections and other `errors`.
- Pharmacy page extended with `TransferPanel` and `DeadlockStressPanel`.
- `db/demo/03_deadlock.sql`: two-session walkthrough.
  - Part A induces a real deadlock (locks taken in opposing order) →
    Postgres aborts one transaction with `40P01`.
  - Part B repeats in canonical order → no deadlock, both finish.

**Acceptance check that PASSED at end of M6**
```
attempts=500  parallelism=64  A=4  B=5  initial 50+50=100
=> successes=500  rejections=0  deadlocks=0  errors=0
   final 66+34=100  (mass conserved, no deadlock)
```

### Hotfix during M6 — CORS for the browser-preview proxy

- The Cascade browser preview runs at `http://127.0.0.1:<random>`,
  which did not match the CORS allow-list
  (`http://localhost:5173`, `http://*:5173`).
- POSTs were rejected with `403 Forbidden: Invalid CORS request`;
  GETs slipped through as "simple" CORS requests.
- Fixed in `SecurityConfig.corsConfigurationSource()` to allow any
  `localhost`, `127.0.0.1`, or RFC-1918 host on any port (dev only).

---

## 3. Completed milestones (M7 – M9)

> The detailed plans below were the implementation specs and are kept here
> for reference. Everything they describe is now committed.

### M7 — Two-Phase Commit (criterion #4) — DONE

**Delivered files:**
- `backend/src/main/java/com/dhms/config/PeerDataSourceConfig.java` —
  exposes a `Map<Integer, PeerInfo>` per node so the coordinator can open
  raw JDBC connections to peer databases.
- `backend/src/main/java/com/dhms/inventory/TwoPhaseTransferService.java`
  — full PREPARE / COMMIT PREPARED / ROLLBACK PREPARED protocol with a
  `failAfterPrepare` switch for the demo.
- `backend/src/main/java/com/dhms/inventory/RemoteTransferRequest.java`
  / `RemoteTransferResult.java`.
- `InventoryController#remoteTransfer` →
  `POST /api/inventory/remote-transfer?failAfterPrepare=...`.
- `frontend/src/pages/Pharmacy.jsx` — `RemoteTransferPanel` with target
  branch dropdown, quantity input, and "Crash after PREPARE" checkbox.
- `db/demo/04_twophase.sql` — manual two-session walkthrough.
- `docker-compose.uni.yml` — `max_prepared_transactions=100` baked in.
- `application-node{1,2,3}.properties` — `dhms.peer.{branchId}` URLs.

**Original M7 design (kept for reference, all implemented above):**

**Goal:** cross-node stock transfer (branch A → branch B) commits
atomically on both nodes or rolls back on both.

**Mechanism:** Postgres native 2PC.
- `PREPARE TRANSACTION 'gid'` on each participant.
- Coordinator (the backend) decides:
  - All prepared OK → `COMMIT PREPARED 'gid'` on each.
  - Any prepare failed → `ROLLBACK PREPARED 'gid'` on any that prepared,
    `ROLLBACK` on any that didn't.

**Prerequisite:** Postgres `max_prepared_transactions > 0` (default is 0,
which disables 2PC). Will be set to `64` in `docker-compose.uni.yml`
on all three nodes, requires container recreation.

**New files to add**
- `backend/.../inventory/TwoPhaseTransferService.java`
  - Two `JdbcTemplate` instances (local node + remote node), configured
    in `DataSourceConfig.java`.
  - Method `transfer(branchFrom, branchTo, medicineId, qty, actor)`:
    1. Generate a global transaction id `gid` = UUID.
    2. On local: `BEGIN; SELECT ... FOR UPDATE` (canonical order by
       branch_id, medicine_id); `UPDATE stock -= qty`; `INSERT audit`;
       `PREPARE TRANSACTION 'gid_local'`.
    3. On remote: same with `+= qty`; `PREPARE TRANSACTION 'gid_remote'`.
    4. If both prepared OK → `COMMIT PREPARED` on both.
    5. If either prepare failed → `ROLLBACK PREPARED` / `ROLLBACK` on
       the other and surface 409.
  - All inter-node JDBC calls run on a bounded executor with timeouts.
- `backend/.../inventory/TransferRemoteRequest.java` (REST DTO with
  `targetBranchId`, `medicineId`, `quantity`).
- `backend/.../inventory/InventoryController` new endpoint
  `POST /api/inventory/remote-transfer`.
- `backend/.../inventory/TwoPhaseFailureSimulator.java` — feature flag
  (`dhms.demo.fail-after-prepare=true`) that throws after the first
  PREPARE so the demo can show the ROLLBACK-PREPARED path.
- `db/demo/04_twophase.sql` — walkthrough that:
  - Lists `pg_prepared_xacts` after a forced crash mid-transfer.
  - Shows manual `COMMIT PREPARED` / `ROLLBACK PREPARED` recovery.

**Frontend changes**
- `Pharmacy.jsx`: a new `RemoteTransferPanel` with target-branch
  dropdown (calls `/api/cluster/branches`), plus a "simulate failure
  after prepare" checkbox.

**Acceptance test (M7)**
```
GIVEN  branch 1 medicine 4 stock = 50
       branch 2 medicine 4 stock = 50
WHEN   POST /api/inventory/remote-transfer
       { targetBranchId: 2, medicineId: 4, quantity: 10 }
THEN   branch 1 stock == 40
       branch 2 stock == 60
       audit_log on BOTH nodes has 'remote-transfer-out' / 'remote-transfer-in'

WHEN   same call with ?failAfterPrepare=true
THEN   neither stock changes  (both ROLLBACK PREPARED)
       pg_prepared_xacts is empty on both nodes within 5 s
```

### M8 — Fault tolerance (criterion #5) — DONE

**Delivered:**
- `PatientController#listGlobal` (`GET /api/patients/global`) catches any
  FDW failure, falls back to the local fragment, and returns
  `{ degraded: true, missingBranches: [...], error: ... }`.
- `ClusterController#nodes` (`GET /api/cluster/nodes`) pings each peer's
  DB and returns per-node UP/DOWN status with errors.
- `ClusterController#prepared` (`GET /api/cluster/prepared`) exposes
  `pg_prepared_xacts` so an in-flight 2PC orphan is visible from the UI.
- `Cluster.jsx` — `NodeHealthPanel` with green/red badges,
  `PreparedXactsPanel`, `LocksPanel`, `GlobalPatientsPanel` with degraded
  banner.
- `db/demo/05_autonomy.sql` — full PowerShell + psql walkthrough.

**Original M8 design (kept for reference):**

**Goal:** the read path keeps working when one node is down.

**Mechanism (pragmatic, scoped to one demo day):**
- Add a read-path fallback in `PatientService.listGlobal()`:
  - Try `SELECT * FROM global_patients` (uses FDW).
  - On `SQLState 08006` / `08001` / connection timeout from any peer:
    catch, log, and fall back to `SELECT * FROM patients` (local only)
    plus a `degraded: true` flag in the JSON response.
- `Cluster` page displays a per-node up/down badge driven by
  `/api/cluster/health` against each peer host.
- Per-node `pg_dump`-based backup script `scripts/backup.ps1` and
  `scripts/restore.ps1` (manual replica seeding for the runbook).

**Acceptance test (M8)**
```
GIVEN  cluster is healthy
WHEN   `docker stop dhms-pg3`
THEN   GET /api/cluster/health from node1 marks pg3 DOWN within 5 s
       GET /api/patients still returns rows from branches 1 + 2
       Response has  "degraded": true,  "missingBranches": [3]
WHEN   `docker start dhms-pg3`
THEN   within 10 s, /api/cluster/health flips pg3 to UP
       GET /api/patients no longer reports degraded
```

### M9 — Demo polish + runbook — DONE

**Delivered:**
- `DEMO_RUNBOOK.md` — full 5-minute demo-day script with PowerShell
  commands and UI clicks per criterion.
- `README.md` — one-page quick start (build, seed, run, point a browser).
- `dhms-uni/TEST_CASES.md` — comprehensive manual verification plan
  (14 tests, ~30 minutes).
- All 5 pages have loading states, empty states, and consistent
  red/amber/emerald error / warning / success banners.
- Inventory page exposes Sell, Stress, Local-transfer, Deadlock-stress,
  and Remote-transfer panels in a single Pharmacy view.

---

## 4. Verification checklist (run before demo)

Each row corresponds to one of the six evaluation criteria. To declare
the project DONE, every row must pass.

### Setup (run once)
```powershell
# from C:\Users\KinG_Maker\Desktop\ADBMS PROJECT\dhms-uni
.\scripts\dev-up.ps1                 # docker compose + wait healthy
.\scripts\seed-all.ps1               # idempotent seed on all 3 nodes
$env:Path = 'C:\Maven\apache-maven-3.9.9\bin;' + $env:Path
mvn -q -B -DskipTests package -f .\backend\pom.xml
# start backend on node1 in the background
Start-Process java -ArgumentList '-jar', '.\backend\target\dhms-uni-backend.jar', '--spring.profiles.active=node1'
# start frontend dev server
Start-Process cmd '/c npm run dev' -WorkingDirectory .\frontend
```

### Criterion #1 — Distributed fragmentation (M1 + M4)
```powershell
# 1a. each node only stores its own branch
docker exec dhms-pg1 psql -U dhms -d dhms -c "SELECT DISTINCT branch_id FROM patients;"
# expected: 1 row,  1
docker exec dhms-pg2 psql -U dhms -d dhms -c "SELECT DISTINCT branch_id FROM patients;"
# expected: 1 row,  2
docker exec dhms-pg3 psql -U dhms -d dhms -c "SELECT DISTINCT branch_id FROM patients;"
# expected: 1 row,  3

# 1b. trying to insert a wrong-branch row is rejected
docker exec dhms-pg1 psql -U dhms -d dhms -c "INSERT INTO patients (branch_id, ...) VALUES (2, ...);"
# expected: ERROR  new row for relation "patients" violates check constraint

# 1c. global view stitches all three together
docker exec dhms-pg1 psql -U dhms -d dhms -c "SELECT branch_id, count(*) FROM global_patients GROUP BY branch_id ORDER BY 1;"
# expected: 3 rows, one per branch
```

### Criterion #2 — Concurrency control (M5)
```powershell
$h = @{ Authorization = 'Basic ' + [Convert]::ToBase64String([Text.Encoding]::UTF8.GetBytes('admin:admin123')); 'Content-Type' = 'application/json' }
docker exec dhms-pg1 psql -U dhms -d dhms -c "UPDATE pharmacy_inventory SET stock = 100 WHERE branch_id=1 AND medicine_id=5;"
Invoke-RestMethod -Uri 'http://localhost:8080/api/inventory/stress-test' -Method POST -Headers $h `
  -Body '{"medicineId":5,"attempts":500,"parallelism":64}'
# expected:  successes=100, rejections=400, errors=0, finalStock=0
docker exec dhms-pg1 psql -U dhms -d dhms -tAc "SELECT count(*) FROM pharmacy_inventory WHERE stock < 0;"
# expected:  0
```

### Criterion #3 — Deadlock prevention (M6)
```powershell
docker exec dhms-pg1 psql -U dhms -d dhms -c "UPDATE pharmacy_inventory SET stock = 50 WHERE branch_id=1 AND medicine_id IN (4,5);"
$r = Invoke-RestMethod -Uri 'http://localhost:8080/api/inventory/deadlock-stress' -Method POST -Headers $h `
  -Body '{"medicineIdA":4,"medicineIdB":5,"attempts":500,"parallelism":64}'
# expected:  deadlocks=0  errors=0
$r.initialStockA + $r.initialStockB -eq $r.finalStockA + $r.finalStockB
# expected:  True
```

### Criterion #4 — 2PC (M7, pending)
```powershell
docker exec dhms-pg1 psql -U dhms -d dhms -c "UPDATE pharmacy_inventory SET stock = 50 WHERE branch_id=1 AND medicine_id=4;"
docker exec dhms-pg2 psql -U dhms -d dhms -c "UPDATE pharmacy_inventory SET stock = 50 WHERE branch_id=2 AND medicine_id=4;"
Invoke-RestMethod -Uri 'http://localhost:8080/api/inventory/remote-transfer' -Method POST -Headers $h `
  -Body '{"targetBranchId":2,"medicineId":4,"quantity":10}'
# expected: source 40, target 60, two audit rows
# now force a failure
Invoke-RestMethod -Uri 'http://localhost:8080/api/inventory/remote-transfer?failAfterPrepare=true' -Method POST -Headers $h `
  -Body '{"targetBranchId":2,"medicineId":4,"quantity":10}'
# expected: 500/409 response, stocks UNCHANGED on both nodes
docker exec dhms-pg1 psql -U dhms -d dhms -c "SELECT * FROM pg_prepared_xacts;"
docker exec dhms-pg2 psql -U dhms -d dhms -c "SELECT * FROM pg_prepared_xacts;"
# expected: empty on both within 5 s
```

### Criterion #5 — Fault tolerance (M8, pending)
```powershell
docker stop dhms-pg3
Invoke-RestMethod -Uri 'http://localhost:8080/api/patients' -Headers $h
# expected: rows for branches 1 + 2 only,  degraded=true,  missingBranches=[3]
docker start dhms-pg3
Start-Sleep 10
Invoke-RestMethod -Uri 'http://localhost:8080/api/patients' -Headers $h
# expected: all 3 branches, degraded=false
```

### Criterion #6 — UI + DB walkthrough (M3 + M9)
- Browser at `http://localhost:5173` shows all 5 pages, each populated
  with live data.
- The 5 `db/demo/*.sql` scripts run cleanly end-to-end with the
  comments matching what the user sees.
- `DEMO_RUNBOOK.md` matches the live behavior step for step.

---

## 5. Open issues / known gotchas

- After laptop reboot the Postgres data persists (Docker named volumes),
  but the backend / Vite processes do not — they must be restarted.
  See "Setup" above.
- The Cascade browser preview opens a proxy on a random port. The CORS
  allow-list now covers any localhost / 127.0.0.1 dev port.
- `max_prepared_transactions=0` (current default) WILL block M7 until
  the compose file is updated and the volumes / containers are recreated.
- The audit_log row counts grow each demo run; not pruned. Use
  `scripts/reset-demo-data.ps1` (todo) before a clean run.

---

## 6. Files to be added or modified per remaining milestone

| Milestone | New files | Modified files |
|-----------|-----------|----------------|
| M7  | `TwoPhaseTransferService.java`, `TransferRemoteRequest.java`, `TwoPhaseFailureSimulator.java`, `db/demo/04_twophase.sql` | `docker-compose.uni.yml` (`max_prepared_transactions=64`), `InventoryController.java`, `Pharmacy.jsx`, `application-node1/2/3.yml` (peer DB URLs) |
| M8  | `db/demo/05_failover.sql`, `scripts/backup.ps1`, `scripts/restore.ps1` | `Cluster.jsx`, `ClusterController.java`, `PatientService.java` (fallback path) |
| M9  | `DEMO_RUNBOOK.md`, `scripts/smoke.ps1` | `README.md`, polish across pages |

---

*End of progress doc. Update this file whenever a milestone closes.*
