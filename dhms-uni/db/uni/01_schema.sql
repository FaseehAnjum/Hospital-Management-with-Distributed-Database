-- db/uni/01_schema.sql
-- The six (and only six) tables of DHMS-Uni. Applied identically on every
-- node by scripts/seed-all.ps1. What differs between nodes is the DATA
-- (per the per-node seed files), not the schema.
--
-- Fragmentation strategy (PROJECT_PLAN.md section 4):
--   REPLICATED      branches, medicines
--   FRAGMENTED      patients, pharmacy_inventory, bills, audit_log   (by branch_id)
--
-- PK convention for fragmented tables:
--   (branch_id, id) so that the pair is globally unique across the cluster.
--   `id` is a BIGSERIAL: unique only within the node, which is fine because
--   the global_* views always carry branch_id alongside it.

BEGIN;

-- -----------------------------------------------------------------------------
-- 1. branches  (REPLICATED reference data)
-- -----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS branches (
    branch_id   INTEGER       PRIMARY KEY,
    code        VARCHAR(8)    NOT NULL UNIQUE,        -- ISB / LHR / KHI
    city        VARCHAR(64)   NOT NULL,
    name        VARCHAR(128)  NOT NULL,
    created_at  TIMESTAMPTZ   NOT NULL DEFAULT now()
);

-- -----------------------------------------------------------------------------
-- 2. medicines  (REPLICATED reference data)
-- -----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS medicines (
    medicine_id   INTEGER        PRIMARY KEY,
    name          VARCHAR(128)   NOT NULL,
    manufacturer  VARCHAR(128)   NOT NULL,
    unit_price    NUMERIC(10,2)  NOT NULL CHECK (unit_price >= 0),
    created_at    TIMESTAMPTZ    NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS idx_medicines_name ON medicines (lower(name));

-- -----------------------------------------------------------------------------
-- 3. patients  (FRAGMENTED by branch_id)
-- -----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS patients (
    id          BIGSERIAL,
    branch_id   INTEGER       NOT NULL REFERENCES branches(branch_id),
    cnic        VARCHAR(15)   NOT NULL,
    full_name   VARCHAR(128)  NOT NULL,
    dob         DATE,
    gender      CHAR(1)       CHECK (gender IN ('M','F','O')),
    contact     VARCHAR(32),
    created_at  TIMESTAMPTZ   NOT NULL DEFAULT now(),
    PRIMARY KEY (branch_id, id)
);

-- CNIC is unique within a branch (a patient registered twice at one
-- hospital is a data error). It is NOT globally unique: the same person
-- may legitimately be registered at ISB and LHR; cross-branch lookup is
-- handled by global_patients (Milestone 2).
CREATE UNIQUE INDEX IF NOT EXISTS uq_patients_branch_cnic
    ON patients (branch_id, cnic);

CREATE INDEX IF NOT EXISTS idx_patients_cnic ON patients (cnic);

-- -----------------------------------------------------------------------------
-- 4. pharmacy_inventory  (FRAGMENTED by branch_id)
--    Concurrency-control hotspot. CHECK (stock >= 0) is the database-level
--    backstop that makes "two clients oversell" impossible regardless of
--    application-layer bugs. Evaluation criterion #2.
-- -----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS pharmacy_inventory (
    id           BIGSERIAL,
    branch_id    INTEGER  NOT NULL REFERENCES branches(branch_id),
    medicine_id  INTEGER  NOT NULL REFERENCES medicines(medicine_id),
    stock        INTEGER  NOT NULL CHECK (stock >= 0),
    updated_at   TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (branch_id, id)
);

-- One inventory row per (branch, medicine).
CREATE UNIQUE INDEX IF NOT EXISTS uq_inventory_branch_medicine
    ON pharmacy_inventory (branch_id, medicine_id);

-- -----------------------------------------------------------------------------
-- 5. bills  (FRAGMENTED by branch_id)
--    Used for the distributed aggregation demo: SELECT sum(amount) FROM
--    global_bills runs on PC-1 and the planner pushes per-shard sums to
--    PC-2 and PC-3 (visible in EXPLAIN VERBOSE).
-- -----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS bills (
    id          BIGSERIAL,
    branch_id   INTEGER       NOT NULL REFERENCES branches(branch_id),
    patient_id  BIGINT        NOT NULL,           -- references patients(id) within the same branch
    amount      NUMERIC(12,2) NOT NULL CHECK (amount >= 0),
    status      VARCHAR(16)   NOT NULL DEFAULT 'OPEN'
                              CHECK (status IN ('OPEN','PAID','VOID')),
    created_at  TIMESTAMPTZ   NOT NULL DEFAULT now(),
    PRIMARY KEY (branch_id, id),
    FOREIGN KEY (branch_id, patient_id) REFERENCES patients (branch_id, id)
);

CREATE INDEX IF NOT EXISTS idx_bills_status_created
    ON bills (status, created_at DESC);

-- -----------------------------------------------------------------------------
-- 6. audit_log  (FRAGMENTED by branch_id)
--    Written from inside every locked transaction in the inventory/billing
--    flows. Proves that writes really happened on the node we claim they
--    did, and gives the 2PC walkthrough something concrete to display.
-- -----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS audit_log (
    id          BIGSERIAL,
    branch_id   INTEGER      NOT NULL REFERENCES branches(branch_id),
    actor       VARCHAR(64)  NOT NULL,
    action      VARCHAR(64)  NOT NULL,             -- 'sell', 'transfer.out', 'transfer.in', 'bill.settle', ...
    payload     JSONB        NOT NULL DEFAULT '{}'::jsonb,
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    PRIMARY KEY (branch_id, id)
);

CREATE INDEX IF NOT EXISTS idx_audit_action_created
    ON audit_log (action, created_at DESC);

COMMIT;
