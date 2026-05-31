-- db/uni/04_seed_node1.sql
-- Applied ONLY to PC-1 (Postgres container pg1, branch ISB, branch_id = 1).
--
-- Two halves:
--   (a) REPLICATED reference data: branches + medicines. The exact same rows
--       are inserted by 04_seed_node2.sql and 04_seed_node3.sql, so every
--       node ends up with an identical copy. This is "selective replication"
--       from the rubric (evaluation criterion #6).
--   (b) FRAGMENTED data for branch_id = 1 (ISB) ONLY: patients, inventory,
--       bills, and one audit row. No other branch's rows live here, ever.
--
-- All inserts are idempotent (ON CONFLICT DO NOTHING) so re-running
-- seed-all.ps1 is safe.

BEGIN;

-- =============================================================================
-- (0) Per-node fragmentation enforcement (added M9 hardening).
--
--     The base schema (01_schema.sql) is identical on every node, so it
--     cannot bake-in a "branch_id = 1" CHECK. We add it here, in the
--     node-specific seed, so a misdirected INSERT (e.g. branch_id = 2 hitting
--     this node) is rejected by the database, not just by the application.
--
--     Idempotent: drops the constraint if it exists, then re-adds it.
--     Wrong-branch rows that may have leaked in from earlier test runs
--     are deleted first so the ALTER TABLE ... ADD CONSTRAINT can succeed.
-- =============================================================================
DELETE FROM audit_log          WHERE branch_id <> 1;
DELETE FROM bills              WHERE branch_id <> 1;
DELETE FROM pharmacy_inventory WHERE branch_id <> 1;
DELETE FROM patients           WHERE branch_id <> 1;

ALTER TABLE patients           DROP CONSTRAINT IF EXISTS patients_branch_check;
ALTER TABLE patients           ADD  CONSTRAINT patients_branch_check           CHECK (branch_id = 1);
ALTER TABLE pharmacy_inventory DROP CONSTRAINT IF EXISTS pharmacy_inventory_branch_check;
ALTER TABLE pharmacy_inventory ADD  CONSTRAINT pharmacy_inventory_branch_check CHECK (branch_id = 1);
ALTER TABLE bills              DROP CONSTRAINT IF EXISTS bills_branch_check;
ALTER TABLE bills              ADD  CONSTRAINT bills_branch_check              CHECK (branch_id = 1);
ALTER TABLE audit_log          DROP CONSTRAINT IF EXISTS audit_log_branch_check;
ALTER TABLE audit_log          ADD  CONSTRAINT audit_log_branch_check          CHECK (branch_id = 1);

-- =============================================================================
-- (a) REPLICATED reference data -- identical on every node.
-- =============================================================================
INSERT INTO branches (branch_id, code, city, name) VALUES
    (1, 'ISB', 'Islamabad', 'DHMS Islamabad Branch'),
    (2, 'LHR', 'Lahore',    'DHMS Lahore Branch'),
    (3, 'KHI', 'Karachi',   'DHMS Karachi Branch')
ON CONFLICT (branch_id) DO NOTHING;

INSERT INTO medicines (medicine_id, name, manufacturer, unit_price) VALUES
    (1,  'Panadol Extra',        'GlaxoSmithKline',  12.50),
    (2,  'Brufen 400mg',         'Abbott',           35.00),
    (3,  'Augmentin 625mg',      'GSK',             220.00),
    (4,  'Ventolin Inhaler',     'GSK',             480.00),
    (5,  'Calpol Syrup 120ml',   'GSK',              95.00),
    (6,  'Disprin',              'Reckitt',           8.50),
    (7,  'Loprin 75mg',          'Atco',             75.00),
    (8,  'Risek 20mg',           'Getz Pharma',     150.00),
    (9,  'Lipiget 10mg',         'Getz Pharma',     280.00),
    (10, 'Hilton Multivitamin',  'Hilton Pharma',   320.00)
ON CONFLICT (medicine_id) DO NOTHING;

-- =============================================================================
-- (b) FRAGMENTED data -- branch_id = 1 (ISB) ONLY.
-- =============================================================================

-- Patients (5 rows).
INSERT INTO patients (id, branch_id, cnic, full_name, dob, gender, contact) VALUES
    (1, 1, '61101-1111111-1', 'Ahmed Raza',      '1985-03-12', 'M', '+92-300-1110001'),
    (2, 1, '61101-2222222-2', 'Sara Khan',       '1992-07-04', 'F', '+92-300-1110002'),
    (3, 1, '61101-3333333-3', 'Bilal Hussain',   '1978-11-22', 'M', '+92-300-1110003'),
    (4, 1, '61101-4444444-4', 'Hina Malik',      '2001-01-30', 'F', '+92-300-1110004'),
    (5, 1, '61101-5555555-5', 'Zain ul Abideen', '1969-09-09', 'M', '+92-300-1110005')
ON CONFLICT (branch_id, id) DO NOTHING;
SELECT setval('patients_id_seq', GREATEST((SELECT max(id) FROM patients WHERE branch_id = 1), 1));

-- Inventory: one row per medicine, varied stock levels for the demo.
INSERT INTO pharmacy_inventory (id, branch_id, medicine_id, stock) VALUES
    (1,  1,  1, 500),
    (2,  1,  2, 200),
    (3,  1,  3,  80),
    (4,  1,  4,  40),
    (5,  1,  5, 120),
    (6,  1,  6, 600),
    (7,  1,  7, 150),
    (8,  1,  8,  90),
    (9,  1,  9,  60),
    (10, 1, 10, 110)
ON CONFLICT (branch_id, id) DO NOTHING;
SELECT setval('pharmacy_inventory_id_seq', GREATEST((SELECT max(id) FROM pharmacy_inventory WHERE branch_id = 1), 1));

-- Bills (3 rows).
INSERT INTO bills (id, branch_id, patient_id, amount, status) VALUES
    (1, 1, 1,  1250.00, 'PAID'),
    (2, 1, 2,   480.00, 'OPEN'),
    (3, 1, 3,  3120.50, 'PAID')
ON CONFLICT (branch_id, id) DO NOTHING;
SELECT setval('bills_id_seq', GREATEST((SELECT max(id) FROM bills WHERE branch_id = 1), 1));

-- Seed audit row: marks the node so cluster-wide queries can prove this
-- write happened HERE and not somewhere else.
INSERT INTO audit_log (branch_id, actor, action, payload) VALUES
    (1, 'seed', 'bootstrap', jsonb_build_object('node', 'node1', 'branch', 'ISB'));

COMMIT;
