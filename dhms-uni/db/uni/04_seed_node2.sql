-- db/uni/04_seed_node2.sql
-- Applied ONLY to PC-2 (Postgres container pg2, branch LHR, branch_id = 2).
-- See 04_seed_node1.sql for the structural rationale.

BEGIN;

-- =============================================================================
-- (0) Per-node fragmentation enforcement (see 04_seed_node1.sql for rationale).
-- =============================================================================
DELETE FROM audit_log          WHERE branch_id <> 2;
DELETE FROM bills              WHERE branch_id <> 2;
DELETE FROM pharmacy_inventory WHERE branch_id <> 2;
DELETE FROM patients           WHERE branch_id <> 2;

ALTER TABLE patients           DROP CONSTRAINT IF EXISTS patients_branch_check;
ALTER TABLE patients           ADD  CONSTRAINT patients_branch_check           CHECK (branch_id = 2);
ALTER TABLE pharmacy_inventory DROP CONSTRAINT IF EXISTS pharmacy_inventory_branch_check;
ALTER TABLE pharmacy_inventory ADD  CONSTRAINT pharmacy_inventory_branch_check CHECK (branch_id = 2);
ALTER TABLE bills              DROP CONSTRAINT IF EXISTS bills_branch_check;
ALTER TABLE bills              ADD  CONSTRAINT bills_branch_check              CHECK (branch_id = 2);
ALTER TABLE audit_log          DROP CONSTRAINT IF EXISTS audit_log_branch_check;
ALTER TABLE audit_log          ADD  CONSTRAINT audit_log_branch_check          CHECK (branch_id = 2);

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
-- (b) FRAGMENTED data -- branch_id = 2 (LHR) ONLY.
-- =============================================================================

-- Patients (6 rows -- one duplicate CNIC with node1 to demo cross-branch lookup).
INSERT INTO patients (id, branch_id, cnic, full_name, dob, gender, contact) VALUES
    (1, 2, '35201-1111111-1', 'Faisal Iqbal',   '1990-05-15', 'M', '+92-321-2220001'),
    (2, 2, '35201-2222222-2', 'Ayesha Tariq',   '1988-12-01', 'F', '+92-321-2220002'),
    (3, 2, '35201-3333333-3', 'Usman Shahid',   '1975-04-19', 'M', '+92-321-2220003'),
    (4, 2, '35201-4444444-4', 'Mariam Javed',   '1995-08-23', 'F', '+92-321-2220004'),
    (5, 2, '35201-5555555-5', 'Hamza Ali',      '2003-02-11', 'M', '+92-321-2220005'),
    -- Same CNIC as ISB patient #1: the global_patients view will return both
    -- rows on CNIC search. Useful in the demo to prove fragmentation + union.
    (6, 2, '61101-1111111-1', 'Ahmed Raza',     '1985-03-12', 'M', '+92-321-2220006')
ON CONFLICT (branch_id, id) DO NOTHING;
SELECT setval('patients_id_seq', GREATEST((SELECT max(id) FROM patients WHERE branch_id = 2), 1));

-- Inventory: different stock levels from node1 so totals diverge.
INSERT INTO pharmacy_inventory (id, branch_id, medicine_id, stock) VALUES
    (1,  2,  1, 720),
    (2,  2,  2, 350),
    (3,  2,  3,  60),
    (4,  2,  4,  25),
    (5,  2,  5, 200),
    (6,  2,  6, 450),
    (7,  2,  7, 220),
    (8,  2,  8, 130),
    (9,  2,  9,  45),
    (10, 2, 10,  95)
ON CONFLICT (branch_id, id) DO NOTHING;
SELECT setval('pharmacy_inventory_id_seq', GREATEST((SELECT max(id) FROM pharmacy_inventory WHERE branch_id = 2), 1));

-- Bills (4 rows).
INSERT INTO bills (id, branch_id, patient_id, amount, status) VALUES
    (1, 2, 1,  2200.00, 'PAID'),
    (2, 2, 2,   850.00, 'OPEN'),
    (3, 2, 3,  4400.00, 'PAID'),
    (4, 2, 4,   175.50, 'VOID')
ON CONFLICT (branch_id, id) DO NOTHING;
SELECT setval('bills_id_seq', GREATEST((SELECT max(id) FROM bills WHERE branch_id = 2), 1));

INSERT INTO audit_log (branch_id, actor, action, payload) VALUES
    (2, 'seed', 'bootstrap', jsonb_build_object('node', 'node2', 'branch', 'LHR'));

COMMIT;
