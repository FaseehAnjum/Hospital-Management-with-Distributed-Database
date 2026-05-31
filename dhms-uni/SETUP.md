# DHMS-Uni — Setup Guide for a New Machine

> Hand this document, plus the project folder, to a teammate. By the end of
> it they will have the full Distributed Hospital Management System running
> on their laptop and will know how to verify it works.

Tested target: **Windows 10 / 11 x64, PowerShell 5.1 or 7.x**.
Time to complete from a clean machine: **about 30 minutes**, most of which
is waiting on installers.

---

## 1. What this project actually is

A three-node distributed hospital pharmacy system used as an Advanced
Database Management Systems (ADBMS) university project. Each node is a
fully autonomous tuple of:

- **PostgreSQL 15** (one Docker container per node, ports 5432 / 5433 / 5434)
- **Spring Boot 3** backend (Java 17, listens on `:8080`)
- **React 18** frontend (Vite dev server on `:5173`)

The three PostgreSQL containers talk to each other via the `postgres_fdw`
foreign-data wrapper. Replicated tables (`branches`, `medicines`) live on
every node; fragmented tables (`patients`, `pharmacy_inventory`, `bills`,
`audit_log`) are partitioned by `branch_id`. Cross-node stock transfers
use Postgres native two-phase commit (`PREPARE TRANSACTION` /
`COMMIT PREPARED`).

You do NOT need three physical PCs. The whole cluster runs locally; the
three containers simulate the three "sites".

---

## 2. Software you need to install

Install in this order. Each step has a verification command — do not move
on until that command prints the expected version.

### 2.1 Docker Desktop

Required to run the three Postgres 15 containers.

- Download: https://www.docker.com/products/docker-desktop/
- Pick **"Docker Desktop for Windows - x86_64"**.
- After install, **start Docker Desktop** from the Start menu and wait
  until the whale icon in the system tray is steady (not animating).
- Open PowerShell and verify:
  ```powershell
  docker --version
  docker ps
  ```
  Expected: a `Docker version 27.x` or newer string, and `docker ps`
  returns an empty table without errors.

> If `docker ps` says `error during connect: ... The system cannot find
> the file specified`, Docker Desktop is not running yet. Click its
> tray icon and wait.

### 2.2 Java 17 (Eclipse Temurin)

Required to run the Spring Boot backend.

- Download: https://adoptium.net/temurin/releases/?version=17
- Choose **JDK 17.x.y (LTS), Windows x64, .msi installer**.
- During install, tick **"Set JAVA_HOME environment variable"** and
  **"Add to PATH"**.
- Close and reopen PowerShell so the new PATH is picked up.
- Verify:
  ```powershell
  java -version
  echo $env:JAVA_HOME
  ```
  Expected: `openjdk version "17.0.x"`. `$env:JAVA_HOME` should point at
  something like `C:\Program Files\Eclipse Adoptium\jdk-17.0.x-hotspot`.

### 2.3 Apache Maven 3.9.x

Required to build the backend jar. **Do not install Maven Daemon (mvnd)
— it is not the same tool.**

- Download: https://maven.apache.org/download.cgi → "Binary zip archive"
  (file name `apache-maven-3.9.x-bin.zip`).
- Unzip the archive to `C:\Maven\` so the final path is
  `C:\Maven\apache-maven-3.9.9\` (rename the inner folder if the version
  differs; the project scripts assume **exactly** this path).
- Add `C:\Maven\apache-maven-3.9.9\bin` to your PATH (System Properties
  → Environment Variables → Path → Edit → New), or prefix every Maven
  command with `$env:Path = 'C:\Maven\apache-maven-3.9.9\bin;' + $env:Path`.
- Verify:
  ```powershell
  mvn -version
  ```
  Expected: `Apache Maven 3.9.x` plus the same Java 17 path.

### 2.4 Node.js 20+ and npm

Required for the React frontend.

- Download: https://nodejs.org/en/download/ → "Windows Installer (.msi)"
  → **LTS** (20.x or newer).
- Accept all defaults; the installer adds Node and npm to PATH.
- Close and reopen PowerShell.
- Verify:
  ```powershell
  node --version    # expect v20.x.y or newer
  npm --version     # expect 10.x or newer
  ```

### 2.5 (Optional but recommended) Git

Only if you cloned this project from a repository. If you got the code as
a zip, skip this.

- Download: https://git-scm.com/download/win
- Verify:
  ```powershell
  git --version
  ```

---

## 3. Get the project code

If the code arrived as a folder, just place it at a known location, for
example:

```
C:\Users\<you>\Desktop\ADBMS PROJECT\dhms-uni\
```

The entire DHMS-Uni project lives under `dhms-uni\`. Everything below
assumes you are running PowerShell with that folder as the working
directory:

```powershell
cd "C:\Users\<you>\Desktop\ADBMS PROJECT\dhms-uni"
```

Expected top-level layout:
```
dhms-uni/
  backend/                 (Spring Boot source)
  frontend/                (React source)
  db/
    uni/                   (schema, FDW, seed SQL)
    demo/                  (psql walkthrough scripts)
  scripts/                 (PowerShell helpers)
  docker-compose.uni.yml
  cluster.yml
  README.md
  PROJECT_PLAN.md
  TEST_CASES.md
  DEMO_RUNBOOK.md
  SETUP.md                 (this file)
```

---

## 4. First-time bring-up (one command at a time)

Run these in order. After each one, wait for it to finish before running
the next.

### 4.1 Start the three Postgres containers

```powershell
.\scripts\dev-up.ps1
```

This script does `docker compose -f docker-compose.uni.yml up -d` and
then waits for all three databases (`dhms-pg1`, `dhms-pg2`, `dhms-pg3`)
to become healthy.

**Expected output:** three lines like
`dhms-pg1 is READY (host=localhost port=5432)` and an exit code of 0.

If this is the first time, Docker has to pull the `postgres:15` image
(~150 MB). That can take a few minutes on the first run only.

Verify by hand:
```powershell
docker ps --format "table {{.Names}}\t{{.Status}}"
```
You should see all three containers `Up`, marked `(healthy)`.

### 4.2 Apply the schema and seed data

```powershell
.\scripts\seed-all.ps1
```

This script:
1. Creates the `postgres_fdw` extension on every node.
2. Creates the six tables (`branches`, `medicines`, `patients`,
   `pharmacy_inventory`, `bills`, `audit_log`).
3. Configures FDW foreign servers and imports remote schemas so each
   node can query the other two.
4. Creates the `global_patients`, `global_bills`, `global_inventory`
   distributed views.
5. Inserts the replicated reference data (3 branches, 10 medicines) on
   every node.
6. Inserts the fragmented data for that node only.
7. Installs per-node `CHECK (branch_id = N)` constraints so a stray
   wrong-branch INSERT is rejected by the database itself.

**Expected output:** a wall of `CREATE TABLE / INSERT / ALTER TABLE`
notices, and a final `[seed-all] Done.` line.

The script is idempotent. If something half-runs you can just re-run it.

### 4.3 Build the backend

```powershell
$env:Path = 'C:\Maven\apache-maven-3.9.9\bin;' + $env:Path
mvn -q -B -DskipTests package -f .\backend\pom.xml
```

This produces `backend\target\dhms-uni-backend.jar`. First build downloads
all Spring Boot dependencies (~80 MB into your local Maven cache); later
builds are fast.

**Expected:** the command finishes with no `BUILD FAILURE` and creates
the jar.

### 4.4 Install frontend dependencies

```powershell
cd frontend
npm install
cd ..
```

**Expected:** `added NNN packages in <time>` and no `ERR!` lines.

### 4.5 Start the backend (node1 profile)

```powershell
Start-Process java -ArgumentList '-jar', `
  '.\backend\target\dhms-uni-backend.jar', `
  '--spring.profiles.active=node1' `
  -WindowStyle Hidden
Start-Sleep 12
Invoke-RestMethod http://localhost:8080/api/cluster/health
```

**Expected output:**
```
status    : ok
nodeId    : node1
branch    : ISB
branchId  : 1
timestamp : 2026-...
```

### 4.6 Start the frontend

In a second PowerShell window (so it stays running):
```powershell
cd "C:\Users\<you>\Desktop\ADBMS PROJECT\dhms-uni\frontend"
npm run dev
```

**Expected:** Vite prints `Local: http://localhost:5173/`.

### 4.7 Open the UI

Open your browser to:

```
http://localhost:5173
```

Log in with:
- **Username:** `admin`
- **Password:** `admin123`

(Or `cashier` / `cashier123` for the cashier-role demo.)

The Dashboard should load and show 3 branches plus a distributed patient
count. If it does, you are fully up.

---

## 5. Quick smoke test (proves all 6 criteria work)

Run these four commands; they cover one feature per evaluation criterion.

### 5.1 Distributed query (criterion #1)

```powershell
docker exec dhms-pg1 psql -U dhms -d dhms -c `
  "SELECT branch_id, count(*) FROM global_patients GROUP BY branch_id ORDER BY 1;"
```
**PASS:** three rows, one per branch, all with non-zero counts.

### 5.2 Concurrency control (criterion #2)

Open the UI → **Pharmacy** → **Stress test** panel → defaults → click
**Run stress test**. Result panel must say
`Invariant: stock >= 0 : HOLDS`.

### 5.3 Deadlock prevention (criterion #3)

Same page → **Deadlock stress test** → defaults → click **Run stress**.
Result must say `deadlocks = 0`.

### 5.4 2PC + fault tolerance (criteria #4 + #5)

```powershell
$h = @{ Authorization = 'Basic ' + [Convert]::ToBase64String([Text.Encoding]::UTF8.GetBytes('admin:admin123')) }
# Reset both branches to 50
docker exec dhms-pg1 psql -U dhms -d dhms -c "UPDATE pharmacy_inventory SET stock=50 WHERE branch_id=1 AND medicine_id=4;"
docker exec dhms-pg2 psql -U dhms -d dhms -c "UPDATE pharmacy_inventory SET stock=50 WHERE branch_id=2 AND medicine_id=4;"
# Atomic cross-node transfer
Invoke-RestMethod 'http://localhost:8080/api/inventory/remote-transfer' `
  -Method POST -Headers $h `
  -Body '{"targetBranchId":2,"medicineId":4,"quantity":10}' `
  -ContentType 'application/json'
```
**PASS:** the response shows `sourceStockAfter=40, targetStockAfter=60`
and two non-null audit IDs.

Then stop a node and watch the UI degrade gracefully:
```powershell
docker stop dhms-pg3
```
In the UI go to **Cluster** → **Refresh** Node Health → node3 turns red.
Click **Load global patients** → amber "Degraded mode" banner appears
with `Missing branches: 3`. Local operations on node1 still work.
Restart with `docker start dhms-pg3` and within ~10 seconds the badge
goes green again.

For the full criterion-by-criterion verification, see `TEST_CASES.md`
(14 tests, about 30 minutes).

---

## 6. Day-to-day operation

### Stop everything cleanly

```powershell
# Stop backend
Get-Process java -ErrorAction SilentlyContinue | Stop-Process -Force
# Stop frontend: press Ctrl+C in its window
# Stop databases
.\scripts\dev-down.ps1
```

### Start everything again

```powershell
.\scripts\dev-up.ps1                                                       # containers
Start-Process java -ArgumentList '-jar','.\backend\target\dhms-uni-backend.jar','--spring.profiles.active=node1' -WindowStyle Hidden
cd frontend ; npm run dev                                                  # frontend
```

(No need to re-seed unless you nuked the volumes.)

### Wipe and start completely fresh

```powershell
.\scripts\dev-down.ps1 -PurgeVolumes
.\scripts\dev-up.ps1
.\scripts\seed-all.ps1
```

### If anything mysteriously hangs

Almost always means a previous 2PC test left an orphan `PREPARE TRANSACTION`
holding row locks. Run:

```powershell
.\scripts\cleanup-prepared.ps1
```

This rolls back every dangling prepared transaction on all three nodes
and is safe to re-run any time.

---

## 7. Common errors and fixes

| Error you see | What it means | Fix |
|---|---|---|
| `docker: error during connect ... pipe/docker_engine` | Docker Desktop is not running | Start Docker Desktop, wait until tray icon stops animating |
| `mvn : The term 'mvn' is not recognized` | Maven not on PATH | Prefix `$env:Path = 'C:\Maven\apache-maven-3.9.9\bin;' + $env:Path` before the command, or add it to System PATH |
| `Failed to start bean 'documentationPluginsBootstrapper'` or any Spring `BUILD FAILURE` | Wrong JDK; you have JDK 8 or 11 | Reinstall Eclipse Temurin **17**; check `java -version` shows 17 |
| `port 5432 is already allocated` | You already have a Postgres service running on Windows | Stop the Windows service: `Stop-Service postgresql-x64-*` or change the port in `docker-compose.uni.yml` |
| `port 8080 already in use` | Another app is on 8080 | Find it: `netstat -ano \| findstr :8080`, then `Stop-Process -Id <PID>` |
| Browser shows CORS error or 403 | You navigated by IP instead of localhost | Use exactly `http://localhost:5173`, not `http://127.0.0.1` (the dev config does accept both, but localhost is the safe path) |
| `Invoke-RestMethod` hangs on a POST | You forgot `-ContentType 'application/json'` — PowerShell defaulted to `x-www-form-urlencoded` and Spring is waiting for a JSON body that never arrives | Add `-ContentType 'application/json'` to every POST |
| Any DB operation hangs forever | Orphan prepared transaction from a previous 2PC test | `.\scripts\cleanup-prepared.ps1` |
| `pg_prepared_xacts is not empty` after restart | Backend was killed between PREPARE and COMMIT PREPARED | `.\scripts\cleanup-prepared.ps1` |
| `new row violates check constraint "patients_branch_check"` when adding a patient | You're trying to insert a wrong-branch row on the wrong node — this is **correct** behaviour, change the branch_id to match the node | Not a bug |

---

## 8. What to do next

- Read **`README.md`** for a one-page architectural summary.
- Read **`PROJECT_PLAN.md`** for the full design contract.
- Run through **`TEST_CASES.md`** end-to-end to verify all six
  evaluation criteria pass on your machine.
- Use **`DEMO_RUNBOOK.md`** as the script if you have to present the
  project (e.g. to a professor).

If something in this guide stops working as written, the most likely
cause is a tool version mismatch — check section 2 first.
