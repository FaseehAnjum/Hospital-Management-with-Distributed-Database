# DHMS-Uni Demo Runbook

> Exact step-by-step script for the professor on demo day.
> Total time: ~5 minutes.

---

## Pre-demo setup (do this 10 minutes before)

```powershell
cd "C:\Users\KinG_Maker\Desktop\ADBMS PROJECT\dhms-uni"

# 1. Start the 3-node Postgres cluster
.\scripts\dev-up.ps1

# 2. Seed all nodes (idempotent)
.\scripts\seed-all.ps1

# 3. Build the backend
$env:Path = 'C:\Maven\apache-maven-3.9.9\bin;' + $env:Path
mvn -q -B -DskipTests package -f .\backend\pom.xml

# 4. Start backend on node1
Start-Process java -ArgumentList '-jar', '.\backend\target\dhms-uni-backend.jar', '--spring.profiles.active=node1'

# 5. Start frontend
cd frontend
npm run dev
cd ..
```

Wait for the backend to show "Started DhmsApplication" and the frontend to show the Vite URL.

Open **http://localhost:5173** in your browser. Login: `admin` / `admin123`.

---

## Demo 1: Horizontal Fragmentation (Criterion #1, #6)

**What to show:** Each node only stores its own branch's data; global views stitch them together.

```powershell
# Each node has only its own branch's patients
docker exec dhms-pg1 psql -U dhms -d dhms -c "SELECT DISTINCT branch_id FROM patients;"
# => 1
docker exec dhms-pg2 psql -U dhms -d dhms -c "SELECT DISTINCT branch_id FROM patients;"
# => 2
docker exec dhms-pg3 psql -U dhms -d dhms -c "SELECT DISTINCT branch_id FROM patients;"
# => 3

# Global view unions all three
docker exec dhms-pg1 psql -U dhms -d dhms -c "SELECT branch_id, count(*) FROM global_patients GROUP BY branch_id ORDER BY 1;"
# => 3 rows, one per branch
```

**In the UI:** Go to **Dashboard** — the branches table shows the same 3 branches (replicated reference data). Click "Run cross-node CNIC lookup" to prove FDW works.

---

## Demo 2: Distributed Query Processing (Criterion #1)

**What to show:** EXPLAIN VERBOSE reveals the query planner pushes work to remote nodes.

**In the UI:** Go to **Cluster** page → EXPLAIN VERBOSE panel → select `global_patients` → click **Run EXPLAIN**.

Look for lines containing `Remote SQL` — these prove the planner sends sub-queries to pg2 and pg3 via postgres_fdw.

---

## Demo 3: Concurrency Control (Criterion #2)

**What to show:** Row-level locking prevents overselling.

```powershell
# Reset stock to 100
docker exec dhms-pg1 psql -U dhms -d dhms -c "UPDATE pharmacy_inventory SET stock = 100 WHERE branch_id=1 AND medicine_id=5;"
```

**In the UI:** Go to **Pharmacy** → **Stress test** panel → select medicine #5, attempts=500, parallelism=64 → click **Run stress test**.

**Expected result:**
- successes = 100 (one per stock unit)
- rejections = 400 (stock exhausted)
- errors = 0
- final stock = 0
- Invariant: stock >= 0 : **HOLDS**

---

## Demo 4: Deadlock Prevention (Criterion #3)

**What to show:** Canonical lock ordering eliminates deadlocks.

```powershell
# Reset stocks
docker exec dhms-pg1 psql -U dhms -d dhms -c "UPDATE pharmacy_inventory SET stock = 50 WHERE branch_id=1 AND medicine_id IN (4,5);"
```

**In the UI:** Go to **Pharmacy** → **Deadlock stress test** panel → Medicine A=#4, B=#5, attempts=500, parallelism=64 → click **Run stress**.

**Expected result:**
- deadlocks = **0**
- errors = 0
- stockA + stockB = 100 (mass conserved)
- **PASS**

---

## Demo 5: Two-Phase Commit (Criterion #4)

**What to show:** Cross-node transfer commits atomically on both databases.

```powershell
# Reset stocks on both branches
docker exec dhms-pg1 psql -U dhms -d dhms -c "UPDATE pharmacy_inventory SET stock = 50 WHERE branch_id=1 AND medicine_id=4;"
docker exec dhms-pg2 psql -U dhms -d dhms -c "UPDATE pharmacy_inventory SET stock = 50 WHERE branch_id=2 AND medicine_id=4;"
```

**In the UI:** Go to **Pharmacy** → **Remote transfer (2PC)** panel:
1. Target branch: LHR (branch 2), Medicine: #4, Quantity: 10 → click **Transfer (2PC)**
2. **Expected:** source stock = 40, target stock = 60, audit IDs on both nodes

**Failure simulation:**
1. Check "Crash after PREPARE" checkbox
2. Click Transfer (2PC) again
3. **Expected:** error message, stocks UNCHANGED on both nodes
4. Go to **Cluster** page → **pg_prepared_xacts** → click Refresh → should be **empty** (rollback happened)

**Verify from command line:**
```powershell
docker exec dhms-pg1 psql -U dhms -d dhms -c "SELECT stock FROM pharmacy_inventory WHERE branch_id=1 AND medicine_id=4;"
docker exec dhms-pg2 psql -U dhms -d dhms -c "SELECT stock FROM pharmacy_inventory WHERE branch_id=2 AND medicine_id=4;"
docker exec dhms-pg1 psql -U dhms -d dhms -c "SELECT * FROM pg_prepared_xacts;"
```

---

## Demo 6: Site Autonomy / Fault Tolerance (Criterion #5)

**What to show:** One node goes down; the others keep working.

```powershell
# Stop node 3 (KHI)
docker stop dhms-pg3
```

**In the UI:** Go to **Cluster** page:
1. Click **Refresh** on Node Health → node3 shows **red/DOWN**
2. Click **Load global patients** → shows "Degraded mode", missing branch 3
3. Go to **Pharmacy** → local inventory still works, sell still works
4. Go to **Patients** → local patients still show

```powershell
# Restart node 3
docker start dhms-pg3
Start-Sleep 10
```

**In the UI:** Go back to **Cluster** → Refresh → node3 is **green/UP** again. Global patients now shows all 3 branches.

---

## Talking Points for Viva

| Concept | Where to point |
|---------|---------------|
| Horizontal fragmentation | `db/uni/04_seed_node*.sql` — different data per node |
| Selective replication | `branches` and `medicines` tables — same on every node |
| Distributed query processing | EXPLAIN VERBOSE on Cluster page — "Remote SQL" lines |
| Location transparency | Backend queries `global_*` views, unaware which node owns what |
| Concurrency control | `InventoryService.sell()` — `SELECT FOR UPDATE` + `CHECK(stock>=0)` |
| Deadlock prevention | `InventoryService.localTransfer()` — `min/max(medicine_id)` ordering |
| Distributed transaction / 2PC | `TwoPhaseTransferService` — `PREPARE TRANSACTION` / `COMMIT PREPARED` |
| Site autonomy | Stop a node, others keep working; degraded mode in the UI |
| Fault tolerance | `/api/patients/global` falls back to local on peer failure |
| Distributed indexing | `01_schema.sql` — indexes exist independently on every node |
| Audit trail | `audit_log` table — written inside every locked transaction |
