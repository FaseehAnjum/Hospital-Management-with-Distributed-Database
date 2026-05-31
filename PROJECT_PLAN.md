# DHMS-Uni — Greenfield Build Plan

**Project:** Distributed Hospital Management System — University Edition
**Course:** Advanced Database Management Systems (ADBMS)
**Build mode:** **From scratch, in a brand-new folder.** The existing `adbms project/` directory is reference-only; nothing from it will be copied directly.
**Stack:** PostgreSQL 15 + `postgres_fdw` · Spring Boot 3 (Java 17, Maven) · **React 18 + Vite + Tailwind** · Docker (dev only).
**Deployment target:** 3 PCs on a LAN (evaluation day).

---

## 1. Why a Greenfield Rebuild

The reference project (`README.md`, `FEATURES.md`) is enterprise-grade (Citus, Kafka, Redis, JWT, 8 nodes, CI/CD). For an ADBMS semester project graded by **running on 3 PCs**, that scope hurts more than it helps. We rebuild lean so every line of code maps to a textbook concept the professor will check.

---

## 2. Evaluation Targets (Professor's Rubric)

The new system must visibly demonstrate, on demo day:

1. **Distributed query processing** — a query on one node fetches/joins data living on the other nodes.
2. **Concurrency control** — two clients on two PCs racing to oversell the same medicine are serialized; stock never goes negative.
3. **Deadlock prevention** — two cross-branch transfers (A↔B) running concurrently; ordered locking prevents the deadlock that the buggy version produces.
4. **Distributed transactions / 2PC** — a stock transfer between two nodes atomically commits on both or neither.
5. **Site autonomy & fault tolerance** — one node is disconnected; the others keep serving local queries.
6. **Horizontal fragmentation & selective replication** — each node owns its branch data; reference data is replicated.

Every feature added to the project **must serve at least one** of these six.

---

## 3. Target Architecture

```
        ┌────────────────────────┐   ┌────────────────────────┐   ┌────────────────────────┐
        │   PC-1  (Branch ISB)   │   │   PC-2  (Branch LHR)   │   │   PC-3  (Branch KHI)   │
        │                        │   │                        │   │                        │
        │  React + Vite  :5173   │   │  React + Vite  :5173   │   │  React + Vite  :5173   │
        │        │               │   │        │               │   │        │               │
        │        ▼               │   │        ▼               │   │        ▼               │
        │  Spring Boot   :8080   │   │  Spring Boot   :8080   │   │  Spring Boot   :8080   │
        │        │               │   │        │               │   │        │               │
        │        ▼               │   │        ▼               │   │        ▼               │
        │  PostgreSQL 15 :5432   │◄──┼──► postgres_fdw ◄──────┼──► PostgreSQL 15 :5432   │
        │   + postgres_fdw       │   │   + postgres_fdw       │   │   + postgres_fdw       │
        └────────────────────────┘   └────────────────────────┘   └────────────────────────┘
                       ▲                       ▲                       ▲
                       └───── LAN / Wi-Fi / Tailscale VPN ──────────────┘
```

- Each PC is a **fully autonomous node** (its own DB, backend, UI).
- The **databases** talk to each other directly via `postgres_fdw` — not the backends. Distribution logic lives in the DB layer (textbook expectation).
- Each Spring Boot backend only opens **its local** Postgres connection. The fan-out is transparent.
- **Same codebase on every PC**; behaviour is driven by one config file (`cluster.yml`) and a Spring profile (`node1` / `node2` / `node3`).

### Network modes (no code change between them)
- **Development:** all 3 nodes on one laptop via Docker Compose on ports 5432 / 5433 / 5434.
- **Demo day:** 3 laptops on the same Wi-Fi or an Ethernet switch; FDW server hosts swapped to LAN IPs.
- **Optional WAN proof:** Tailscale VPN — same code, different IPs.

---

## 4. Data Model (Only 6 Tables)

| Table | Strategy | Why |
|---|---|---|
| `branches` | **Replicated** to all nodes | Tiny reference data |
| `medicines` | **Replicated** to all nodes | Drug catalogue used everywhere |
| `patients` | **Fragmented** by `branch_id` | Demonstrates fragmentation; cross-branch lookup via FDW union view |
| `pharmacy_inventory` | **Fragmented** by `branch_id` | Concurrency + deadlock demos |
| `bills` | **Fragmented** by `branch_id` | Distributed aggregation (global revenue) |
| `audit_log` | **Fragmented** by `branch_id` | Proves writes happen on the correct node; used in 2PC demo |

### Cross-node visibility
On each node, on top of the local fragmented table we expose a global view that unions the local table with foreign tables imported from the other 2 nodes:

```sql
CREATE VIEW global_patients AS
  SELECT * FROM patients
  UNION ALL SELECT * FROM patients_node2  -- foreign table → PC-2
  UNION ALL SELECT * FROM patients_node3; -- foreign table → PC-3
```

Same pattern for `global_bills` and `global_inventory`.

---

## 5. New Repo Layout (Build This From Scratch)

Create a sibling folder, e.g. `dhms-uni/`, with:

```
dhms-uni/
├── README.md                       ← quick start (one-pager)
├── PROJECT_PLAN.md                 ← copy of this file
├── DEMO_RUNBOOK.md                 ← exact demo-day script for the professor
├── cluster.yml                     ← node-id → host:port map (single source of truth)
├── docker-compose.uni.yml          ← 3 plain postgres:15 containers (dev only)
│
├── db/
│   ├── uni/
│   │   ├── 00_extensions.sql       ← CREATE EXTENSION postgres_fdw, pgcrypto
│   │   ├── 01_schema.sql           ← 6 tables + indexes + CHECK (stock >= 0)
│   │   ├── 02_fdw_setup.sql        ← SERVER, USER MAPPING, IMPORT FOREIGN SCHEMA
│   │   ├── 03_global_views.sql     ← global_patients / global_bills / global_inventory
│   │   ├── 04_seed_node1.sql       ← ISB rows only
│   │   ├── 04_seed_node2.sql       ← LHR rows only
│   │   └── 04_seed_node3.sql       ← KHI rows only
│   │
│   └── demo/
│       ├── 01_distributed_query.sql   ← EXPLAIN VERBOSE on global_* views
│       ├── 02_concurrency.sql         ← two-session SELECT FOR UPDATE walkthrough
│       ├── 03_deadlock.sql            ← buggy vs fixed (ordered locking)
│       ├── 04_two_phase_commit.sql    ← PREPARE / COMMIT PREPARED across nodes
│       └── 05_autonomy.sql            ← stop a node; show others still work
│
├── backend/                        ← Spring Boot 3, Java 17, Maven
│   ├── pom.xml
│   └── src/main/
│       ├── java/com/dhms/
│       │   ├── DhmsApplication.java
│       │   ├── config/             ← DataSource + basic in-memory security
│       │   ├── auth/               ← plain username + bcrypt password
│       │   ├── branch/             ← branch registry
│       │   ├── patient/            ← local CRUD + /by-cnic via global view
│       │   ├── inventory/          ← sell (locked), transfer (2PC), stress-test
│       │   ├── billing/            ← settle + global revenue aggregation
│       │   └── cluster/            ← /nodes, /explain, /locks, /prepared
│       └── resources/
│           ├── application.properties
│           ├── application-node1.properties
│           ├── application-node2.properties
│           └── application-node3.properties
│
├── frontend/                       ← React 18 + Vite + Tailwind
│   ├── package.json · vite.config.js · tailwind.config.js · index.html
│   └── src/
│       ├── main.jsx · App.jsx · api.js
│       └── pages/
│           ├── Login.jsx
│           ├── Dashboard.jsx       ← global revenue + per-node counts
│           ├── Patients.jsx        ← cross-branch CNIC search
│           ├── Pharmacy.jsx        ← Sell · Transfer · ⚡ Stress-test
│           └── Cluster.jsx         ← nodes, EXPLAIN runner, pg_locks, pg_prepared_xacts
│
└── scripts/
    ├── dev-up.ps1                  ← docker compose up + run 3 schema bootstraps
    ├── dev-down.ps1                ← docker compose down -v
    ├── run-node.ps1                ← starts backend + frontend for a chosen node id
    └── seed-all.ps1                ← applies 04_seed_node*.sql to the right DB each
```

---

## 6. Build Order (Iterative, One Concept at a Time)

Work strictly top-down. Each milestone should be independently demoable.

### Milestone 0 — Scaffold (½ day)
- Create `dhms-uni/` folder.
- Init Spring Boot via `spring init` (web, jdbc, postgres, security, validation).
- Init Vite React project (`npm create vite@latest`) + Tailwind.
- Add `docker-compose.uni.yml` with 3 `postgres:15` services (`pg1`, `pg2`, `pg3` → ports 5432/5433/5434).
- Add `cluster.yml` with node→host:port map.

### Milestone 1 — Schema + Seed on a single DB (½ day)
- Write `db/uni/00_extensions.sql` + `01_schema.sql`.
- Bootstrap script applies schema to all 3 containers; seed scripts apply per-node data.
- Verify counts per node with `psql`.

### Milestone 2 — FDW wiring (1 day) ✦ first ADBMS proof
- Write `db/uni/02_fdw_setup.sql`: each node imports the other two as foreign servers.
- Write `db/uni/03_global_views.sql` with `global_patients`, `global_bills`, `global_inventory`.
- Verify `SELECT count(*) FROM global_patients` on each node returns the sum.
- `EXPLAIN VERBOSE` on each global view — capture screenshot for report (Concept #1).

### Milestone 3 — Backend basics (1 day)
- Spring Boot with one DataSource bound by profile.
- Modules: `auth` (in-memory or DB users + bcrypt), `branch`, `patient` (local CRUD + `/api/patients/by-cnic/{cnic}` reading `global_patients`).
- Per-profile properties files point at the local DB only.

### Milestone 4 — Frontend basics (1 day)
- Pages: Login, Dashboard (placeholder), Patients (cross-branch CNIC search).
- `api.js` reads backend URL from `VITE_API_BASE` env so the same build can run against any node.

### Milestone 5 — Concurrency control (1 day) ✦ Concept #2
- `pharmacy_inventory` table already has `CHECK (stock >= 0)`.
- `InventoryService.sell()` → BEGIN; `SELECT … FOR UPDATE`; verify stock; UPDATE; INSERT `audit_log`; COMMIT.
- Pharmacy page → Sell button.
- ⚡ Stress-test button → fires N parallel `POST /api/inventory/sell` requests; UI shows successes vs rejections and final stock.

### Milestone 6 — Deadlock prevention (½ day) ✦ Concept #3
- `InventoryService.transfer(from, to)` exists in two variants:
  - `transferBuggy()` — locks `from` then `to` in argument order (will deadlock under A↔B).
  - `transfer()` — locks rows in `min(branch_id) → max(branch_id)` order (safe).
- `db/demo/03_deadlock.sql` shows the same in pure SQL.

### Milestone 7 — Distributed transaction / 2PC (1 day) ✦ Concept #4
- `InventoryService.transfer()` opens a connection to the **local** DB and uses `postgres_fdw` to reach the remote shard within a single transaction. Citus-style auto-2PC is enabled by setting `SET LOCAL postgres_fdw.use_remote_estimate = on` + relying on FDW's two-phase commit on remote transactions.
- Alternative (more explicit): backend issues `PREPARE TRANSACTION 'xfer-<uuid>'` on the local DB *and* on the remote (via FDW or a direct JDBC connection), then `COMMIT PREPARED` on both.
- `db/demo/04_two_phase_commit.sql` provides the manual SQL walkthrough.
- Cluster page surfaces `SELECT * FROM pg_prepared_xacts`.

### Milestone 8 — Site autonomy + Cluster page (½ day) ✦ Concepts #5, #6
- `Cluster.jsx`: lists nodes, pings each, runs `EXPLAIN` on a sample fan-out query, shows `pg_locks` and `pg_prepared_xacts`.
- Demo: stop `pg2` container (or unplug PC-2's network); show PC-1 keeps serving local + reference data, and the global views skip the dead shard gracefully (or return a clear error you can show).

### Milestone 9 — Polish + DEMO_RUNBOOK.md (½ day)
- Write the exact step-by-step demo script (see §9).
- Record a backup video in case demo-day network fails.

**Total budget:** ~7 working days for two students.

---

## 7. Concept → Code Mapping (Viva Cheat-Sheet)

| Textbook concept | Where it lives |
|---|---|
| Horizontal fragmentation | `db/uni/04_seed_node*.sql` — each node seeded with its own branch rows |
| Selective replication | `branches`, `medicines` seeded identically on every node |
| Distributed query processing | `db/uni/03_global_views.sql` + `EXPLAIN VERBOSE` via Cluster page |
| Location transparency | Backend only queries `global_*` views — unaware which node owns what |
| Concurrency control | `InventoryService.sell()` → `SELECT … FOR UPDATE` + `CHECK (stock >= 0)` |
| Deadlock prevention | `InventoryService.transfer()` → ordered locking by `min/max(branch_id)` |
| Distributed transaction / 2PC | `InventoryService.transfer()` + `db/demo/04_two_phase_commit.sql` |
| Site autonomy | Each node fully self-contained; stop one and demo it |
| Fault tolerance | Cluster page health checks; foreign-table queries degrade gracefully |
| Distributed indexing | Indexes in `01_schema.sql` exist independently on every node |
| Audit log | Distributed `audit_log` written inside every locked transaction |

---

## 8. Tooling to Install (Per PC)

| Tool | Version | Notes |
|---|---|---|
| PostgreSQL | 15+ | `postgres_fdw` is bundled — enable with `CREATE EXTENSION` |
| JDK | 17 | Adoptium / Temurin |
| Maven | 3.9+ | For building backend |
| Node.js | 20+ | Ships with npm; for Vite frontend |
| Git | latest | To pull the repo |
| Docker Desktop | latest | **Dev only**, for the 3-container compose stack on one laptop |
| pgAdmin **or** DBeaver | latest | Optional — for showing tables/views to professor |

**Windows Firewall:** allow inbound TCP **5432** (Postgres) and **8080** (backend) on the LAN profile.

**Ports per PC:** 5432 (Postgres), 8080 (backend), 5173 (Vite dev server).

---

## 9. Demo-Day Flow (~5 Minutes)

1. **Three laptops side by side**, each running its own Postgres + Spring Boot + Vite dev server. Confirm `cluster.yml` lists LAN IPs.
2. **Fragmentation** — open pgAdmin on each: `SELECT count(*) FROM patients` returns different numbers. Then `SELECT count(*) FROM global_patients` on PC-1 returns the sum.
3. **Distributed query processing** — run `EXPLAIN VERBOSE SELECT … FROM global_bills` on PC-1. Point at the **Remote SQL** lines → optimiser pushed work to PC-2 and PC-3.
4. **Concurrency control** — two teammates click *Sell* on the same medicine row on two PCs at the same instant. Stock decrements exactly twice; never negative; both writes appear in `audit_log`.
5. **Stress test** — press *⚡ Stress test*. 50 parallel sells; final stock matches expectation; `audit_log` shows serialised writes.
6. **Deadlock prevention** — toggle to *buggy* transfer; run A→B on PC-1 and B→A on PC-2 simultaneously → Postgres aborts one with `ERROR: deadlock detected`. Toggle to *fixed* → both succeed.
7. **2PC** — initiate a cross-branch transfer; pause between `PREPARE TRANSACTION` and `COMMIT PREPARED`; `SELECT * FROM pg_prepared_xacts` on both nodes shows the in-flight prepared xact. Commit; the row clears.
8. **Site autonomy** — unplug PC-2's network. PC-2 still serves local patients/inventory. PC-1's global queries skip PC-2 gracefully. Replug → recovery is automatic.

---

## 10. Master Prompt (Paste at the Start of Every AI Session)

> Use this verbatim in any AI coding assistant (Cascade / Cursor / Copilot Chat). It is the single contract that keeps the assistant from drifting back into the enterprise reference implementation.

```text
You are helping me BUILD FROM SCRATCH a university semester project for an
Advanced Database Management Systems (ADBMS) course. We are creating a new
folder `dhms-uni/` and writing every file new. There is a reference
implementation in a sibling folder ("adbms project/") but it is enterprise-
grade (Citus, Kafka, Redis, JWT, 8 nodes, CI/CD) — DO NOT COPY FROM IT.
Treat it as read-only inspiration only.

PROJECT
- Distributed Hospital Management System — University Edition.
- Evaluated by running SIMULTANEOUSLY on 3 PCs over a LAN.
- 3 fully autonomous nodes: PC-1 = branch ISB, PC-2 = LHR, PC-3 = KHI.

NON-NEGOTIABLE ARCHITECTURE
- Each node = PostgreSQL 15 + Spring Boot 3 (Java 17, Maven) + React 18 + Vite + Tailwind.
- Inter-node communication happens in the DATABASE LAYER ONLY via the
  postgres_fdw extension. Backends never call each other over HTTP.
- Same codebase on every PC; per-node behaviour driven by `cluster.yml` and
  Spring profiles `node1` / `node2` / `node3`.
- Dev: 3 Postgres containers on one laptop via docker-compose.uni.yml on
  ports 5432/5433/5434. Demo day: 3 laptops, swap FDW server hosts from
  localhost to LAN IPs (no code change).

DATA MODEL (exactly these 6 tables, nothing else)
- branches, medicines             → REPLICATED reference tables (identical on every node)
- patients, pharmacy_inventory,
  bills, audit_log                → HORIZONTALLY FRAGMENTED by branch_id
- Cross-node reads use union views: global_patients, global_bills,
  global_inventory (local table UNION ALL foreign tables on the other 2 nodes).

EVALUATION CRITERIA EVERY FEATURE MUST SERVE
1. Distributed query processing → EXPLAIN VERBOSE on global_* views shows remote SQL.
2. Concurrency control → SELECT ... FOR UPDATE + CHECK(stock >= 0) on pharmacy_inventory.
3. Deadlock prevention → cross-branch transfer with ordered locking
   (min(branch_id) → max(branch_id)). Keep BOTH a buggy and a fixed code path.
4. Distributed transaction / 2PC → PREPARE TRANSACTION / COMMIT PREPARED
   across two nodes inside InventoryService.transfer().
5. Site autonomy / fault tolerance → unplug one node; others keep working.
6. Horizontal fragmentation + selective replication → visible in seed files and views.

HARD CONSTRAINTS
- DO NOT add Kafka, Redis, Citus, JWT, OAuth, microservices, email/SMS,
  CI/CD, Kubernetes, message queues, GraphQL, server-side rendering,
  Next.js, or anything beyond the 6 evaluation criteria.
- Frontend is React 18 + Vite + Tailwind. NO Next.js.
- Auth is plain username + bcrypt password. No tokens, no sign-up.
- Frontend has exactly 5 pages: Login, Dashboard, Patients, Pharmacy, Cluster.
- Backend has exactly 6 modules: auth, branch, patient, inventory, billing, cluster.
- All SQL lives under db/uni/ (schema + FDW + views + seed) or db/demo/
  (the 5 walkthroughs).
- Target OS is Windows. Provide PowerShell commands, not bash.
- Prefer minimal, focused edits. No emojis in code or comments unless I ask.
- Every file you create must be immediately runnable.

WHEN I ASK FOR A FEATURE
1. Confirm which of the 6 evaluation criteria it serves. If none, push back.
2. State which milestone it belongs to (see PROJECT_PLAN.md §6).
3. Then write the code.

DELIVERABLES THE PROJECT MUST PRODUCE
- README.md (one-page quick start)
- PROJECT_PLAN.md (this spec)
- DEMO_RUNBOOK.md (exact demo-day script for the professor)
- cluster.yml, docker-compose.uni.yml
- db/uni/*.sql, db/demo/*.sql
- backend/ (Spring Boot, 6 modules, 3 profiles)
- frontend/ (React + Vite + Tailwind, 5 pages)
- scripts/ (PowerShell helpers for dev-up, seed, run-node)

Acknowledge this contract before writing any code. Re-read it whenever I
start a new chat session.
```

---

*End of plan. First concrete deliverable to build next:* **Milestone 0 scaffold** (`dhms-uni/` folder + `cluster.yml` + `docker-compose.uni.yml` + empty Spring Boot and Vite skeletons).
