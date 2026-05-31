-- db/demo/04_twophase.sql
-- Two-Phase Commit (2PC) walkthrough using Postgres native prepared transactions.
--
-- Evaluation criterion #4: Distributed transactions / 2PC.
--
-- This script demonstrates the PREPARE TRANSACTION / COMMIT PREPARED protocol
-- manually in psql. The backend (TwoPhaseTransferService.java) automates the
-- same protocol via JDBC.
--
-- Prerequisites:
--   - max_prepared_transactions >= 1 on all nodes (set to 100 in docker-compose.uni.yml)
--   - Stock rows exist for the chosen medicine on both branches
--
-- Run from TWO separate psql sessions (one connected to pg1, one to pg2).

-- ============================================================================
-- PART A: Verify max_prepared_transactions is enabled
-- ============================================================================

-- On any node:
SHOW max_prepared_transactions;
-- Expected: 100 (NOT 0)

-- If this shows 0, the docker-compose command line is missing
-- -c max_prepared_transactions=100 and 2PC will be disabled.

-- ============================================================================
-- PART B: Normal 2PC flow (both sides commit)
-- ============================================================================

-- Check initial stocks:
-- Session 1 (pg1, branch 1):
--   SELECT stock FROM pharmacy_inventory WHERE branch_id = 1 AND medicine_id = 4;
-- Session 2 (pg2, branch 2):
--   SELECT stock FROM pharmacy_inventory WHERE branch_id = 2 AND medicine_id = 4;

-- Step 1: BEGIN on both sessions

-- Session 1 (pg1):
BEGIN;
SELECT stock FROM pharmacy_inventory WHERE branch_id = 1 AND medicine_id = 4 FOR UPDATE;
UPDATE pharmacy_inventory SET stock = stock - 10, updated_at = now()
 WHERE branch_id = 1 AND medicine_id = 4;
INSERT INTO audit_log (branch_id, actor, action, payload)
VALUES (1, 'demo', 'remote-transfer-out',
        '{"medicine_id":4,"quantity":10,"target_branch":2}'::jsonb);
PREPARE TRANSACTION 'demo-xfer-src';

-- Session 2 (pg2):
BEGIN;
SELECT stock FROM pharmacy_inventory WHERE branch_id = 2 AND medicine_id = 4 FOR UPDATE;
UPDATE pharmacy_inventory SET stock = stock + 10, updated_at = now()
 WHERE branch_id = 2 AND medicine_id = 4;
INSERT INTO audit_log (branch_id, actor, action, payload)
VALUES (2, 'demo', 'remote-transfer-in',
        '{"medicine_id":4,"quantity":10,"source_branch":1}'::jsonb);
PREPARE TRANSACTION 'demo-xfer-dst';

-- Step 2: Inspect prepared transactions (run on either node or both)
SELECT * FROM pg_prepared_xacts;
-- Expected: two rows, one per gid ('demo-xfer-src' and 'demo-xfer-dst')

-- Step 3: COMMIT PREPARED on both

-- Session 1 (pg1):
COMMIT PREPARED 'demo-xfer-src';

-- Session 2 (pg2):
COMMIT PREPARED 'demo-xfer-dst';

-- Step 4: Verify
-- Session 1: SELECT stock FROM pharmacy_inventory WHERE branch_id = 1 AND medicine_id = 4;
--   Expected: original - 10
-- Session 2: SELECT stock FROM pharmacy_inventory WHERE branch_id = 2 AND medicine_id = 4;
--   Expected: original + 10
-- Both: SELECT * FROM pg_prepared_xacts;
--   Expected: empty (both committed)

-- ============================================================================
-- PART C: Failed 2PC flow (rollback after prepare)
-- ============================================================================

-- This demonstrates what happens when the coordinator crashes between
-- PREPARE and COMMIT. The prepared transactions remain in pg_prepared_xacts
-- until manually resolved.

-- Session 1 (pg1):
BEGIN;
UPDATE pharmacy_inventory SET stock = stock - 5, updated_at = now()
 WHERE branch_id = 1 AND medicine_id = 4;
PREPARE TRANSACTION 'demo-fail-src';

-- Now simulate a crash: do NOT commit. Instead, check:
SELECT * FROM pg_prepared_xacts;
-- Expected: one row with gid = 'demo-fail-src'

-- The stock change is NOT visible to other transactions:
-- (from another connection to pg1)
SELECT stock FROM pharmacy_inventory WHERE branch_id = 1 AND medicine_id = 4;
-- Expected: unchanged (the prepared txn holds the change in limbo)

-- Recovery: ROLLBACK PREPARED to undo the change
ROLLBACK PREPARED 'demo-fail-src';

SELECT * FROM pg_prepared_xacts;
-- Expected: empty

SELECT stock FROM pharmacy_inventory WHERE branch_id = 1 AND medicine_id = 4;
-- Expected: back to the value before the failed transfer

-- ============================================================================
-- PART D: Using the REST API
-- ============================================================================

-- Normal transfer (from PowerShell):
-- $h = @{ Authorization = 'Basic ' + [Convert]::ToBase64String([Text.Encoding]::UTF8.GetBytes('admin:admin123')); 'Content-Type' = 'application/json' }
-- Invoke-RestMethod -Uri 'http://localhost:8080/api/inventory/remote-transfer' -Method POST -Headers $h -Body '{"targetBranchId":2,"medicineId":4,"quantity":10}'

-- Simulated failure (shows ROLLBACK PREPARED path):
-- Invoke-RestMethod -Uri 'http://localhost:8080/api/inventory/remote-transfer?failAfterPrepare=true' -Method POST -Headers $h -Body '{"targetBranchId":2,"medicineId":4,"quantity":5}'
-- Expected: 500 error, stocks unchanged on both nodes

-- Verify no orphaned prepared transactions:
-- docker exec dhms-pg1 psql -U dhms -d dhms -c "SELECT * FROM pg_prepared_xacts;"
-- docker exec dhms-pg2 psql -U dhms -d dhms -c "SELECT * FROM pg_prepared_xacts;"
-- Expected: both empty
