# DHMS-Uni — Distributed Hospital Management System (University Edition)

> ADBMS semester project: 3 autonomous nodes on a LAN, each running PostgreSQL 15 + Spring Boot 3 + React 18.

## Quick Start (Dev — Single Laptop)

### Prerequisites

| Tool | Version |
|------|---------|
| Docker Desktop | latest |
| JDK | 17+ |
| Maven | 3.9+ |
| Node.js | 20+ |
| Git | latest |

### 1. Start the 3-node Postgres cluster

```powershell
cd dhms-uni
.\scripts\dev-up.ps1
```

This runs `docker compose up` with 3 Postgres 15 containers (pg1:5432, pg2:5433, pg3:5434), applies schema, FDW wiring, global views, and waits for health checks.

### 2. Seed data

```powershell
.\scripts\seed-all.ps1
```

Loads branch-specific patients, medicines, and inventory on each node.

### 3. Build and run the backend

```powershell
$env:Path = 'C:\Maven\apache-maven-3.9.9\bin;' + $env:Path
mvn -q -B -DskipTests package -f .\backend\pom.xml
java -jar .\backend\target\dhms-uni-backend.jar --spring.profiles.active=node1
```

Profiles: `node1` (ISB, port 5432), `node2` (LHR, port 5433), `node3` (KHI, port 5434).

### 4. Start the frontend

```powershell
cd frontend
npm install
npm run dev
```

Open **http://localhost:5173** — login with `admin` / `admin123`.

## Architecture

```
PC-1 (ISB)          PC-2 (LHR)          PC-3 (KHI)
React :5173         React :5173         React :5173
Spring :8080        Spring :8080        Spring :8080
PG :5432  <--FDW--> PG :5433  <--FDW--> PG :5434
```

- Same codebase on every PC; behavior driven by Spring profiles.
- Inter-node communication happens in the **database layer only** via `postgres_fdw`.
- Dev mode: all 3 nodes on one laptop via Docker Compose.
- Demo day: 3 laptops on the same LAN; swap `cluster.yml` hosts to LAN IPs.

## Data Model (6 Tables)

| Table | Strategy | Purpose |
|-------|----------|---------|
| `branches` | Replicated | Reference data |
| `medicines` | Replicated | Drug catalogue |
| `patients` | Fragmented by branch_id | Patient registry |
| `pharmacy_inventory` | Fragmented by branch_id | Concurrency + deadlock demos |
| `bills` | Fragmented by branch_id | Distributed aggregation |
| `audit_log` | Fragmented by branch_id | Transaction audit trail |

## Evaluation Criteria Covered

1. **Distributed query processing** — `EXPLAIN VERBOSE` on `global_*` views shows remote SQL
2. **Concurrency control** — `SELECT FOR UPDATE` + `CHECK(stock >= 0)` on pharmacy_inventory
3. **Deadlock prevention** — Ordered locking by `min/max(medicine_id)`
4. **Distributed transactions / 2PC** — `PREPARE TRANSACTION` / `COMMIT PREPARED` across nodes
5. **Site autonomy / fault tolerance** — Stop a node; others keep serving local queries
6. **Horizontal fragmentation + selective replication** — Visible in seed files and views

## Pages

| Page | Purpose |
|------|---------|
| Login | HTTP Basic auth (admin/cashier) |
| Dashboard | Node identity, branch list, cross-node CNIC lookup |
| Patients | Local + global patient listing, create |
| Pharmacy | Sell, stress test, local transfer, deadlock stress, remote 2PC transfer |
| Cluster | Node health, EXPLAIN runner, pg_locks, pg_prepared_xacts, global patients |

## Demo Day

See [DEMO_RUNBOOK.md](DEMO_RUNBOOK.md) for the exact step-by-step demo script.

## Project Structure

```
dhms-uni/
  cluster.yml                    -- node identity config
  docker-compose.uni.yml         -- 3 Postgres containers (dev only)
  db/uni/                        -- schema, FDW, views, seed
  db/demo/                       -- SQL walkthroughs for each criterion
  backend/                       -- Spring Boot 3, Java 17, Maven
  frontend/                      -- React 18 + Vite + Tailwind
  scripts/                       -- PowerShell helpers
  DEMO_RUNBOOK.md                -- demo-day script
  PROJECT_PLAN.md                -- full specification
```
