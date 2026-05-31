-- db/uni/04_seed_node3.sql
-- Applied ONLY to PC-3 (Postgres container pg3, branch KHI, branch_id = 3).
-- See 04_seed_node1.sql for the structural rationale.

BEGIN;

-- =============================================================================
-- (0) Per-node fragmentation enforcement (see 04_seed_node1.sql for rationale).
-- =============================================================================
DELETE FROM audit_log          WHERE branch_id <> 3;
DELETE FROM bills              WHERE branch_id <> 3;
DELETE FROM pharmacy_inventory WHERE branch_id <> 3;
DELETE FROM patients           WHERE branch_id <> 3;

ALTER TABLE patients           DROP CONSTRAINT IF EXISTS patients_branch_check;
ALTER TABLE patients           ADD  CONSTRAINT patients_branch_check           CHECK (branch_id = 3);
ALTER TABLE pharmacy_inventory DROP CONSTRAINT IF EXISTS pharmacy_inventory_branch_check;
ALTER TABLE pharmacy_inventory ADD  CONSTRAINT pharmacy_inventory_branch_check CHECK (branch_id = 3);
ALTER TABLE bills              DROP CONSTRAINT IF EXISTS bills_branch_check;
ALTER TABLE bills              ADD  CONSTRAINT bills_branch_check              CHECK (branch_id = 3);
ALTER TABLE audit_log          DROP CONSTRAINT IF EXISTS audit_log_branch_check;
ALTER TABLE audit_log          ADD  CONSTRAINT audit_log_branch_check          CHECK (branch_id = 3);

-- =============================================================================
-- (a) REPLICATED reference data -- identical rows on every node.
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
-- (b) FRAGMENTED data -- branch_id = 3 (KHI) ONLY.
-- =============================================================================

-- Patients (4 rows).
INSERT INTO patients (id, branch_id, cnic, full_name, dob, gender, contact) VALUES
    (1, 3, '42101-1111111-1', 'Imran Yousuf',   '1982-06-10', 'M', '+92-333-3330001'),
    (2, 3, '42101-2222222-2', 'Nida Rauf',      '1996-10-25', 'F', '+92-333-3330002'),
    (3, 3, '42101-3333333-3', 'Ali Hamza',      '1971-03-03', 'M', '+92-333-3330003'),
    (4, 3, '42101-4444444-4', 'Sana Bashir',    '1998-12-19', 'F', '+92-333-3330004')
ON CONFLICT (branch_id, id) DO NOTHING;
SELECT setval('patients_id_seq', GREATEST((SELECT max(id) FROM patients WHERE branch_id = 3), 1));

-- Inventory: deliberately low on a few items so cross-branch transfers in
-- M7 have something to do.
INSERT INTO pharmacy_inventory (id, branch_id, medicine_id, stock) VALUES
    (1,  3,  1, 300),
    (2,  3,  2, 150),
    (3,  3,  3,  10),
    (4,  3,  4,   5),
    (5,  3,  5,  80),
    (6,  3,  6, 700),
    (7,  3,  7, 100),
    (8,  3,  8,  60),
    (9,  3,  9,  20),
    (10, 3, 10, 140)
ON CONFLICT (branch_id, id) DO NOTHING;
SELECT setval('pharmacy_inventory_id_seq', GREATEST((SELECT max(id) FROM pharmacy_inventory WHERE branch_id = 3), 1));

-- Bills (2 rows).
INSERT INTO bills (id, branch_id, patient_id, amount, status) VALUES
    (1, 3, 1,   650.00, 'PAID'),
    (2, 3, 2,  1980.00, 'OPEN')
ON CONFLICT (branch_id, id) DO NOTHING;
SELECT setval('bills_id_seq', GREATEST((SELECT max(id) FROM bills WHERE branch_id = 3), 1));

INSERT INTO audit_log (branch_id, actor, action, payload) VALUES
    (3, 'seed', 'bootstrap', jsonb_build_object('node', 'node3', 'branch', 'KHI'));

COMMIT;
