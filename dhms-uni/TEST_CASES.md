# DHMS-Uni — Manual Verification Test Cases

> Step-by-step test plan to confirm every feature in the project contract is
> implemented and working. Each test maps to one or more of the 6 evaluation
> criteria. Run them in order — later tests assume the cluster is up.

| # | Test                                  | Criteria served | Time |
|---|---------------------------------------|-----------------|------|
| 0 | Environment bring-up                  | (prerequisite)  |  3 m |
| 1 | Horizontal fragmentation              | #1, #6          |  2 m |
| 2 | Selective replication                 | #1              |  1 m |
| 3 | Distributed query processing (FDW)    | #1              |  2 m |
| 4 | EXPLAIN VERBOSE shows pushdown        | #1              |  1 m |
| 5 | HTTP Basic auth + role gating         | #6              |  2 m |
| 6 | Concurrency control (no oversell)     | #2              |  2 m |
| 7 | Deadlock prevention                   | #3              |  2 m |
| 8 | 2PC happy path                        | #4              |  2 m |
| 9 | 2PC failure path (ROLLBACK PREPARED)  | #4              |  2 m |
| 10| Site autonomy / fault tolerance       | #5              |  3 m |
| 11| 5-page UI walkthrough                 | #6              |  3 m |
| 12| Audit trail                           | (cross-cutting) |  1 m |
| 13| Negative / validation tests           | #6              |  2 m |
| 14| Acceptance summary                    | all             |  1 m |

Total: ~30 minutes of manual checking.

---

## Test 0 — Environment bring-up

### 0.1 Start the 3-node Postgres cluster
```powershell
cd "C:\Users\KinG_Maker\Desktop\ADBMS PROJECT\dhms-uni"
.\scripts\dev-up.ps1
```
**PASS criteria:** all three of `dhms-pg1`, `dhms-pg2`, `dhms-pg3` reach `READY`.

### 0.2 Verify 2PC is enabled on every node
```powershell
foreach ($n in 'dhms-pg1','dhms-pg2','dhms-pg3') {
  Write-Host -NoNewline "$n -> "
  docker exec $n psql -U dhms -d dhms -tAc 'SHOW max_prepared_transactions;'
}
```
**PASS criteria:** each line prints `100`. (`0` would silently break Test 8/9.)

### 0.3 Seed all nodes (idempotent)
```powershell
.\scripts\seed-all.ps1
```
**PASS criteria:** script exits 0; no `ERROR` lines.

> The seed scripts now also install per-node CHECK constraints
> (`patients_branch_check`, `pharmacy_inventory_branch_check`,
> `bills_branch_check`, `audit_log_branch_check`) and delete any
> wrong-branch rows left behind by earlier tests. If you ran any tests
> on this database before this fix, you **must** re-run `seed-all.ps1`
> once before continuing.

### 0.4 Clean any orphan 2PC transactions (if any)
A previous interrupted 2PC test may have left rows in `pg_prepared_xacts`
that hold locks on inventory rows. Run the cleanup once before starting
Tests 6, 7, 8, 9:
```powershell
.\scripts\cleanup-prepared.ps1
```
**PASS criteria:** the script prints `0 prepared xact(s)` for all three
nodes at the end.

### 0.5 Build and start the backend
```powershell
$env:Path = 'C:\Maven\apache-maven-3.9.9\bin;' + $env:Path
mvn -q -B -DskipTests package -f .\backend\pom.xml
Start-Process java -ArgumentList '-jar', `
  '.\backend\target\dhms-uni-backend.jar', `
  '--spring.profiles.active=node1'
```
Wait ~15 s, then:
```powershell
Invoke-RestMethod http://localhost:8080/api/cluster/health
```
**PASS criteria:** JSON response with `status=ok, nodeId=node1, branchId=1`.

### 0.6 Start the frontend
```powershell
cd frontend ; npm run dev
```
Open `http://localhost:5173` and log in as `admin` / `admin123`.
**PASS criteria:** Dashboard loads without errors.

---

## Test 1 — Horizontal fragmentation (criterion #1, #6)

**Goal:** every fragmented table on each node holds ONLY that node's branch.

### 1.1 Per-node fragment isolation
```powershell
foreach ($n in 'dhms-pg1','dhms-pg2','dhms-pg3') {
  Write-Host "--- $n ---"
  docker exec $n psql -U dhms -d dhms -c `
    "SELECT 'patients' AS t, branch_id, count(*) FROM patients GROUP BY branch_id
     UNION ALL
     SELECT 'inventory', branch_id, count(*) FROM pharmacy_inventory GROUP BY branch_id
     UNION ALL
     SELECT 'bills', branch_id, count(*) FROM bills GROUP BY branch_id
     ORDER BY 1, 2;"
}
```
**PASS criteria:**
- `dhms-pg1` rows ALL show `branch_id = 1` (and ONLY 1).
- `dhms-pg2` rows ALL show `branch_id = 2`.
- `dhms-pg3` rows ALL show `branch_id = 3`.
- No row mixes branches across nodes.

### 1.2 CHECK constraint blocks wrong-branch INSERT
The `patients_branch_check` constraint is installed by `seed-all.ps1`
(see step 0.3). If you skipped re-seeding, run it now:
```powershell
.\scripts\seed-all.ps1
```
Then attempt a foreign-branch INSERT on node1:
```powershell
docker exec dhms-pg1 psql -U dhms -d dhms -c "INSERT INTO patients (branch_id, cnic, full_name, dob, gender, contact) VALUES (2, '99999-9999999-9', 'BAD', '2000-01-01', 'M', '0300-0000000');"
```
**PASS criteria:** the command fails with
```
ERROR:  new row for relation "patients" violates check constraint "patients_branch_check"
```
Repeat against `dhms-pg2` (with `branch_id=3`) and `dhms-pg3` (with
`branch_id=1`) to confirm every node enforces its own branch.

---

## Test 2 — Selective replication (criterion #1)

**Goal:** `branches` and `medicines` are identical on every node.

```powershell
foreach ($n in 'dhms-pg1','dhms-pg2','dhms-pg3') {
  Write-Host -NoNewline "$n branches="
  docker exec $n psql -U dhms -d dhms -tAc 'SELECT count(*) FROM branches;'
  Write-Host -NoNewline "$n medicines="
  docker exec $n psql -U dhms -d dhms -tAc 'SELECT count(*) FROM medicines;'
}
```
**PASS criteria:** all three nodes report **identical** counts for both tables
(e.g. `branches=3`, `medicines=10`).

### 2.1 UI verification
Open `http://localhost:5173` → **Dashboard**.
**PASS criteria:** "Replicated branches" panel lists all 3 branches.

---

## Test 3 — Distributed query processing via FDW (criterion #1)

**Goal:** `global_*` views fetch from all 3 nodes through `postgres_fdw`.

### 3.1 From psql
```powershell
docker exec dhms-pg1 psql -U dhms -d dhms -c `
  "SELECT branch_id, count(*) FROM global_patients GROUP BY branch_id ORDER BY 1;"
```
**PASS criteria:** exactly **3 rows** — one per branch — with non-zero counts.

### 3.2 From the API (cross-node CNIC lookup)
Pick a known CNIC from any node:
```powershell
docker exec dhms-pg2 psql -U dhms -d dhms -tAc `
  "SELECT cnic FROM patients LIMIT 1;"
```
Then from node1's backend:
```powershell
$h = @{ Authorization = 'Basic ' + [Convert]::ToBase64String([Text.Encoding]::UTF8.GetBytes('admin:admin123')) }
Invoke-RestMethod "http://localhost:8080/api/patients/by-cnic/<the-cnic>" -Headers $h
```
**PASS criteria:** returns the patient row; `branchId` field equals **2**, proving
node1 fetched data physically owned by node2.

### 3.3 UI verification
Dashboard → click **Run cross-node CNIC lookup**.
**PASS criteria:** result row shows up with the foreign branch number.

---

## Test 4 — EXPLAIN VERBOSE proves pushdown (criterion #1)

**Goal:** the query planner sends predicate-pushed sub-queries to remote nodes,
not naive cross-node hash joins.

### 4.1 In the UI
**Cluster** page → **EXPLAIN VERBOSE** panel → select `global_patients` →
**Run EXPLAIN**.

**PASS criteria:** the plan text contains lines like
```
Foreign Scan ...
  Remote SQL: SELECT id, branch_id, cnic, ... FROM public.patients
```
There must be at least **two** `Remote SQL` blocks (one per peer).

### 4.2 From psql
```powershell
docker exec dhms-pg1 psql -U dhms -d dhms -c "EXPLAIN VERBOSE SELECT * FROM global_patients WHERE cnic = '00000-0000000-0';"
```
**PASS criteria:** plan shows `Remote SQL` with the `WHERE cnic = ...`
clause **inlined** into the remote query (predicate pushdown), not applied
locally after fetching.

---

## Test 5 — HTTP Basic auth + role gating (criterion #6)

### 5.1 Anonymous request is rejected
```powershell
try { Invoke-RestMethod http://localhost:8080/api/patients }
catch { Write-Host "got: $($_.Exception.Response.StatusCode.value__)" }
```
**PASS criteria:** prints `got: 401`.

### 5.2 Cashier may sell but not access admin-only operations
```powershell
$cashier = @{ Authorization = 'Basic ' + [Convert]::ToBase64String([Text.Encoding]::UTF8.GetBytes('cashier:cashier123')); 'Content-Type' = 'application/json' }
# Cashier can read inventory
Invoke-RestMethod http://localhost:8080/api/inventory -Headers $cashier
# Cashier can sell  (MUST include -ContentType, otherwise PowerShell sends
# application/x-www-form-urlencoded and the request appears to hang.)
Invoke-RestMethod http://localhost:8080/api/inventory/sell -Method POST -Headers $cashier `
  -Body '{"medicineId":4,"quantity":1}' -ContentType 'application/json'
```
**PASS criteria:** both succeed (200 / sell result).

### 5.3 UI logout works
Login as admin → top-right **Logout** → redirected to `/login`.
**PASS criteria:** Visiting `/dashboard` directly redirects back to `/login`.

---

## Test 6 — Concurrency control: no oversell (criterion #2)

**Goal:** N parallel sells on the same row never drive `stock` below zero.

### 6.1 Reset stock to a known value
```powershell
docker exec dhms-pg1 psql -U dhms -d dhms -c `
  "UPDATE pharmacy_inventory SET stock = 100 WHERE branch_id=1 AND medicine_id=5;"
```

### 6.2 Run the stress test
**Pharmacy** page → **Stress test** panel → Medicine `#5`, attempts `500`,
parallelism `64` → **Run stress test**.

**PASS criteria:**
- `successes = 100` (one per stock unit).
- `rejections = 400` (insufficient-stock 409s — EXPECTED).
- `errors = 0`.
- `final stock = 0`.
- The "Invariant" panel says **HOLDS**.

### 6.3 Database safety net
```powershell
docker exec dhms-pg1 psql -U dhms -d dhms -tAc `
  "SELECT count(*) FROM pharmacy_inventory WHERE stock < 0;"
```
**PASS criteria:** prints `0`. (The `CHECK (stock >= 0)` constraint is the
last line of defence; it should never have to fire.)

---

## Test 7 — Deadlock prevention (criterion #3)

**Goal:** N parallel transfers between rows A and B in random direction
produce **zero** deadlocks.

### 7.1 Reset both rows
```powershell
docker exec dhms-pg1 psql -U dhms -d dhms -c `
  "UPDATE pharmacy_inventory SET stock = 50 WHERE branch_id=1 AND medicine_id IN (4,5);"
```

### 7.2 Run the stress
**Pharmacy** page → **Deadlock stress test** → A=`#4`, B=`#5`,
attempts `500`, parallelism `64` → **Run stress**.

**PASS criteria:**
- `successes = 500`.
- `rejections = 0`.
- **`deadlocks = 0`** (this is the headline number).
- `errors = 0`.
- `Initial A + B == Final A + B` (mass conserved).
- Result panel shows green **PASS**.

### 7.3 Verify no row went negative
```powershell
docker exec dhms-pg1 psql -U dhms -d dhms -c `
  "SELECT medicine_id, stock FROM pharmacy_inventory WHERE branch_id=1 AND medicine_id IN (4,5) ORDER BY 1;"
```
**PASS criteria:** both stocks `>= 0`; their sum equals the original
`50 + 50 = 100`.

### 7.4 Optional — induce a deadlock manually (proof the prevention is real)
Follow `db/demo/03_deadlock.sql` Part A (locks taken in opposing order).
**PASS criteria:** Postgres reports `ERROR: deadlock detected (40P01)`.
Then Part B runs the same scenario in canonical order and finishes cleanly.

---

## Test 8 — 2PC happy path (criterion #4)

**Goal:** cross-node transfer commits atomically on both nodes.

### 8.1 Reset both branches
```powershell
docker exec dhms-pg1 psql -U dhms -d dhms -c "UPDATE pharmacy_inventory SET stock = 50 WHERE branch_id=1 AND medicine_id=4;"
docker exec dhms-pg2 psql -U dhms -d dhms -c "UPDATE pharmacy_inventory SET stock = 50 WHERE branch_id=2 AND medicine_id=4;"
```

### 8.2 Trigger a remote transfer from the UI
**Pharmacy** page → **Remote transfer (2PC)** panel:
- Target branch: `LHR (branch 2)`
- Medicine: `#4`
- Quantity: `10`
- "Crash after PREPARE": **OFF**
- Click **Transfer (2PC)**.

**PASS criteria (UI):**
- Indigo result block shows `gid`, `Source stock after = 40`,
  `Target stock after = 60`, both audit IDs populated.
- Footer says "Both nodes committed atomically".

### 8.3 Verify both databases independently
```powershell
docker exec dhms-pg1 psql -U dhms -d dhms -tAc "SELECT stock FROM pharmacy_inventory WHERE branch_id=1 AND medicine_id=4;"
docker exec dhms-pg2 psql -U dhms -d dhms -tAc "SELECT stock FROM pharmacy_inventory WHERE branch_id=2 AND medicine_id=4;"
docker exec dhms-pg1 psql -U dhms -d dhms -c "SELECT * FROM pg_prepared_xacts;"
docker exec dhms-pg2 psql -U dhms -d dhms -c "SELECT * FROM pg_prepared_xacts;"
```
**PASS criteria:** stocks are `40` and `60`; both `pg_prepared_xacts` empty.

### 8.4 Audit trail
```powershell
docker exec dhms-pg1 psql -U dhms -d dhms -c "SELECT id, action, payload FROM audit_log WHERE action='remote-transfer-out' ORDER BY id DESC LIMIT 1;"
docker exec dhms-pg2 psql -U dhms -d dhms -c "SELECT id, action, payload FROM audit_log WHERE action='remote-transfer-in'  ORDER BY id DESC LIMIT 1;"
```
**PASS criteria:** both rows exist, both contain the same `gid` value
(after stripping the `-src` / `-dst` suffix).

---

## Test 9 — 2PC failure path (criterion #4)

**Goal:** if anything fails AFTER local PREPARE, both sides roll back; no
half-committed state, no orphan in `pg_prepared_xacts`.

### 9.1 Capture the "before" stocks
```powershell
$before1 = docker exec dhms-pg1 psql -U dhms -d dhms -tAc "SELECT stock FROM pharmacy_inventory WHERE branch_id=1 AND medicine_id=4;"
$before2 = docker exec dhms-pg2 psql -U dhms -d dhms -tAc "SELECT stock FROM pharmacy_inventory WHERE branch_id=2 AND medicine_id=4;"
"before: pg1=$before1 pg2=$before2"
```

### 9.2 Trigger the simulated crash
**Pharmacy** page → **Remote transfer (2PC)**:
- Target branch: `LHR`
- Medicine: `#4`
- Quantity: `5`
- "Crash after PREPARE": **ON**
- Click **Transfer (2PC)**.

**PASS criteria (UI):** red error banner mentions
`SIMULATED FAILURE after local PREPARE`.

### 9.3 Verify rollback
```powershell
$after1 = docker exec dhms-pg1 psql -U dhms -d dhms -tAc "SELECT stock FROM pharmacy_inventory WHERE branch_id=1 AND medicine_id=4;"
$after2 = docker exec dhms-pg2 psql -U dhms -d dhms -tAc "SELECT stock FROM pharmacy_inventory WHERE branch_id=2 AND medicine_id=4;"
"after:  pg1=$after1 pg2=$after2"
docker exec dhms-pg1 psql -U dhms -d dhms -c "SELECT * FROM pg_prepared_xacts;"
docker exec dhms-pg2 psql -U dhms -d dhms -c "SELECT * FROM pg_prepared_xacts;"
```
**PASS criteria:**
- `after.pg1 == before.pg1` (no decrement).
- `after.pg2 == before.pg2` (no increment).
- Both `pg_prepared_xacts` are **empty** (the catch block ran
  `ROLLBACK PREPARED`).

### 9.4 UI cluster monitor
**Cluster** page → **pg_prepared_xacts** panel → Refresh.
**PASS criteria:** "No in-flight prepared transactions."

---

## Test 10 — Site autonomy / fault tolerance (criterion #5)

**Goal:** one node down does not break the others; the application
gracefully degrades.

### 10.1 Confirm baseline
```powershell
$h = @{ Authorization = 'Basic ' + [Convert]::ToBase64String([Text.Encoding]::UTF8.GetBytes('admin:admin123')) }
Invoke-RestMethod http://localhost:8080/api/cluster/nodes -Headers $h | ConvertTo-Json -Compress
```
**PASS criteria:** all three nodes show `status=UP`.

### 10.2 Simulate a node failure
```powershell
docker stop dhms-pg3
Start-Sleep 5
```

### 10.3 Cluster page reflects degradation
**Cluster** page → **Refresh** Node Health.
**PASS criteria:**
- node1 = green/UP, node2 = green/UP, node3 = **red/DOWN**.

### 10.4 Global patients endpoint falls back
**Cluster** page → **Load global patients**.
**PASS criteria:**
- amber banner: "Degraded mode: showing local data only.
  Missing branches: 3."
- Patient list still shows rows for branches 1 (and may include 2 only if
  that node's FDW link to pg3 isn't tripping the fallback — see note below).

```powershell
Invoke-RestMethod http://localhost:8080/api/patients/global -Headers $h | ConvertTo-Json
```
**PASS criteria:** `degraded=true`, `missingBranches=[3]`.

### 10.5 Local operations still work on node1
- **Patients** page → list shows local rows.
- **Pharmacy** page → click **Sell** on any row → succeeds.
- The **Sell** still writes to `audit_log` even with node3 down.

### 10.6 Recover and re-verify
```powershell
docker start dhms-pg3
Start-Sleep 10
```
**Cluster** page → Refresh → all green again.
Click **Load global patients** → green banner; full count restored.

---

## Test 11 — 5-page UI walkthrough (criterion #6)

Walk every page. Each must load without console errors and render the data.

### 11.1 Login
- Wrong password → red banner, no redirect.
- Right password → redirects to `/dashboard`.

### 11.2 Dashboard
- Node identity card shows current node + branch.
- Replicated branches table populated (3 rows).
- "Distributed patient count" = sum across all 3 branches.

### 11.3 Patients
- Local patients table populated.
- Cross-branch CNIC search returns rows from another branch.
- "Add patient" form creates a row visible after refresh.

### 11.4 Pharmacy
- Inventory table populated.
- **Sell** button decrements stock and appends to audit_log.
- **Stress test** / **Local transfer** / **Deadlock stress** /
  **Remote transfer (2PC)** panels all visible and functional.

### 11.5 Cluster
- All 5 sections visible: Node health, EXPLAIN, pg_prepared_xacts,
  pg_locks, Global patients.
- Each "Refresh" / "Run" button triggers a network call (check
  DevTools Network tab returns 200).

**PASS criteria for Test 11:** every checkbox above is true.

---

## Test 12 — Audit trail

Every write that modifies inventory must leave an `audit_log` row.

```powershell
docker exec dhms-pg1 psql -U dhms -d dhms -c `
  "SELECT action, count(*) FROM audit_log GROUP BY action ORDER BY action;"
```
**PASS criteria:** appears in the result, depending on which tests you
ran:
- `sell`
- `local-transfer`
- `remote-transfer-out` (and `remote-transfer-in` on pg2)

Each row's `payload` JSONB has `medicine_id`, `quantity`, and a
correlation id (`gid` for 2PC).

---

## Test 13 — Negative / validation tests (criterion #6)

### 13.1 Sell with quantity 0 is rejected
```powershell
Invoke-RestMethod http://localhost:8080/api/inventory/sell -Method POST -Headers $h `
  -Body '{"medicineId":4,"quantity":0}' -ContentType 'application/json' -ErrorAction SilentlyContinue
```
**PASS criteria:** HTTP 400 with `quantity must be at least 1`.

### 13.2 Local transfer to same medicine is rejected
```powershell
Invoke-RestMethod http://localhost:8080/api/inventory/local-transfer -Method POST -Headers $h `
  -Body '{"fromMedicineId":4,"toMedicineId":4,"quantity":1}' -ContentType 'application/json' -ErrorAction SilentlyContinue
```
**PASS criteria:** HTTP 400 with `fromMedicineId must differ from toMedicineId`.

### 13.3 Remote transfer to local branch is rejected
```powershell
Invoke-RestMethod http://localhost:8080/api/inventory/remote-transfer -Method POST -Headers $h `
  -Body '{"targetBranchId":1,"medicineId":4,"quantity":1}' -ContentType 'application/json' -ErrorAction SilentlyContinue
```
**PASS criteria:** HTTP 500/400 with message containing "same as local branch".

### 13.4 Insufficient stock is rejected with HTTP 409
Reset `medicine_id=4` to `stock=0`, then sell:
```powershell
docker exec dhms-pg1 psql -U dhms -d dhms -c "UPDATE pharmacy_inventory SET stock=0 WHERE branch_id=1 AND medicine_id=4;"
Invoke-RestMethod http://localhost:8080/api/inventory/sell -Method POST -Headers $h `
  -Body '{"medicineId":4,"quantity":1}' -ContentType 'application/json' -ErrorAction SilentlyContinue
```
**PASS criteria:** HTTP 409 with `InsufficientStockException` message.

---

## Test 14 — Acceptance summary

Tick every box. Anything unchecked is a hole that must be fixed before the
demo.

### Project contract checklist

- [ ] **Tables** — exactly 6: `branches`, `medicines`, `patients`,
      `pharmacy_inventory`, `bills`, `audit_log`.
- [ ] **Frontend pages** — exactly 5: Login, Dashboard, Patients, Pharmacy,
      Cluster.
- [ ] **Backend modules** — exactly 6: `auth`, `branch`, `patient`,
      `inventory`, `billing`, `cluster`.
- [ ] **No banned tech** — no Kafka, Redis, Citus, JWT, OAuth,
      microservices, Next.js, CI/CD config.
- [ ] **Auth** — HTTP Basic + BCrypt + in-memory user store only.
- [ ] **OS / shell** — every command is PowerShell, runs on Windows.
- [ ] **Files** — every file in the repo is immediately runnable.

### Six evaluation criteria

| # | Criterion                                | Test #s | Status |
|---|------------------------------------------|---------|--------|
| 1 | Distributed data fragmentation + replication + global queries | 1, 2, 3, 4 | [ ] |
| 2 | Concurrency control                      | 6       | [ ]    |
| 3 | Deadlock prevention                      | 7       | [ ]    |
| 4 | Atomic distributed transaction (2PC)     | 8, 9    | [ ]    |
| 5 | Fault tolerance / site autonomy          | 10      | [ ]    |
| 6 | Working UI + walkthrough                 | 5, 11, 13 | [ ]  |

### Deliverables

- [ ] `README.md`
- [ ] `PROJECT_PLAN.md`
- [ ] `DEMO_RUNBOOK.md`
- [ ] `TEST_CASES.md` (this file)
- [ ] `cluster.yml`, `docker-compose.uni.yml`
- [ ] `db/uni/*.sql` (extensions, schema, FDW, views, seeds)
- [ ] `db/demo/*.sql` (5 walkthroughs)
- [ ] `backend/` — Spring Boot, 6 modules, 3 profiles
- [ ] `frontend/` — React + Vite + Tailwind, 5 pages
- [ ] `scripts/` — PowerShell helpers (`dev-up`, `dev-down`,
      `seed-all`, `run-node`, `cleanup-prepared`)

If every box is ticked, the project meets the contract end-to-end.

---

## Appendix — Quick reset between tests

If any test gets stuck (UPDATE never returns, transfer hangs), the cause is
almost always an orphan prepared transaction from an earlier 2PC attempt
holding a row lock. Run the cleanup FIRST, then reset stocks:

```powershell
# 1. Roll back any orphan 2PC transactions (frees the row locks)
.\scripts\cleanup-prepared.ps1

# 2. Reset all stocks to 100 on node1 (medicines 1..10)
docker exec dhms-pg1 psql -U dhms -d dhms -c `
  "UPDATE pharmacy_inventory SET stock = 100 WHERE branch_id = 1;"

# Truncate audit_log everywhere
foreach ($n in 'dhms-pg1','dhms-pg2','dhms-pg3') {
  docker exec $n psql -U dhms -d dhms -c "TRUNCATE audit_log RESTART IDENTITY;"
}
```

Full nuke + reseed:
```powershell
.\scripts\dev-down.ps1 -PurgeVolumes
.\scripts\dev-up.ps1
.\scripts\seed-all.ps1
```
