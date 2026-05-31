-- db/demo/03_deadlock.sql
--
-- TWO-SESSION WALKTHROUGH for criterion #3 (deadlock prevention).
--
-- Open two psql sessions on dhms-pg1:
--   docker exec -it dhms-pg1 psql -U dhms -d dhms     -- session A
--   docker exec -it dhms-pg1 psql -U dhms -d dhms     -- session B
--
-- The script has two halves:
--   PART A -- forces a real deadlock by violating the canonical lock order.
--             Postgres will detect it and abort one transaction with
--             SQLSTATE 40P01.
--   PART B -- repeats the same scenario in canonical (medicine_id ASC)
--             order. No deadlock occurs because both sessions take min(id)
--             first and one simply waits for the other.
--
-- The two halves together constitute the proof that the application's
-- canonical-order locking strategy is what prevents the cycle. The demo
-- runbook also has the React UI button equivalent
-- (POST /api/inventory/deadlock-stress) which fires 500 parallel attempts
-- and reports deadlocks=0 once canonical order is in place.

-- =========================================================================
-- PART A -- demonstrate the cycle (DO NOT do this in production!)
-- =========================================================================

-- ---- step 0 ----
-- Reset stocks for predictable output.
UPDATE pharmacy_inventory SET stock = 50
 WHERE branch_id = 1 AND medicine_id IN (4, 5);

-- ---- step 1 (session A) ----
BEGIN;
-- A locks medicine 4 first (the "wrong" order on purpose).
SELECT id, medicine_id, stock
  FROM pharmacy_inventory
 WHERE branch_id = 1 AND medicine_id = 4
 FOR UPDATE;

-- ---- step 2 (session B) ----
BEGIN;
-- B locks medicine 5 first (also wrong order). Both rows are now held.
SELECT id, medicine_id, stock
  FROM pharmacy_inventory
 WHERE branch_id = 1 AND medicine_id = 5
 FOR UPDATE;

-- ---- step 3 (session A) ----
-- A now tries to take medicine 5 -> blocks behind B.
SELECT id, medicine_id, stock
  FROM pharmacy_inventory
 WHERE branch_id = 1 AND medicine_id = 5
 FOR UPDATE;

-- ---- step 4 (session B) ----
-- B now tries to take medicine 4 -> would block behind A. Postgres detects
-- the cycle within deadlock_timeout (default 1s) and aborts ONE of the two
-- transactions with: ERROR: deadlock detected   SQLSTATE: 40P01
SELECT id, medicine_id, stock
  FROM pharmacy_inventory
 WHERE branch_id = 1 AND medicine_id = 4
 FOR UPDATE;

-- One of A or B has now received "ERROR: deadlock detected". The other
-- continues. Roll back both for cleanup.
ROLLBACK;
-- (run ROLLBACK in the surviving session too)

-- =========================================================================
-- PART B -- canonical-order locking, NO deadlock possible
-- =========================================================================

-- ---- step 5 (session A) ----
BEGIN;
-- A locks the LOWER medicine_id first (canonical order).
SELECT stock FROM pharmacy_inventory
 WHERE branch_id = 1 AND medicine_id = 4
 FOR UPDATE;

-- ---- step 6 (session B) ----
BEGIN;
-- B also locks the LOWER medicine_id first. B now WAITS behind A for that
-- single row -- there is no cycle, no deadlock, just a normal wait.
SELECT stock FROM pharmacy_inventory
 WHERE branch_id = 1 AND medicine_id = 4
 FOR UPDATE;
-- ^ blocks until A finishes.

-- ---- step 7 (session A) ----
-- A takes the second lock and finishes its transfer logic.
SELECT stock FROM pharmacy_inventory
 WHERE branch_id = 1 AND medicine_id = 5
 FOR UPDATE;

UPDATE pharmacy_inventory
   SET stock = stock - 1
 WHERE branch_id = 1 AND medicine_id = 4;
UPDATE pharmacy_inventory
   SET stock = stock + 1
 WHERE branch_id = 1 AND medicine_id = 5;

INSERT INTO audit_log (branch_id, actor, action, payload)
VALUES (1, 'demo/A', 'local-transfer',
        '{"from_medicine_id":4,"to_medicine_id":5,"quantity":1}'::jsonb);

COMMIT;

-- ---- step 8 (session B, now unblocked) ----
-- B's blocked SELECT FOR UPDATE returns immediately with the new value.
-- B proceeds normally with the second lock and its own transfer.
SELECT stock FROM pharmacy_inventory
 WHERE branch_id = 1 AND medicine_id = 5
 FOR UPDATE;

UPDATE pharmacy_inventory
   SET stock = stock - 1
 WHERE branch_id = 1 AND medicine_id = 5;
UPDATE pharmacy_inventory
   SET stock = stock + 1
 WHERE branch_id = 1 AND medicine_id = 4;

INSERT INTO audit_log (branch_id, actor, action, payload)
VALUES (1, 'demo/B', 'local-transfer',
        '{"from_medicine_id":5,"to_medicine_id":4,"quantity":1}'::jsonb);

COMMIT;

-- ---- step 9 (either session) ----
-- Final state: stock unchanged net (mass conserved).
SELECT medicine_id, stock
  FROM pharmacy_inventory
 WHERE branch_id = 1 AND medicine_id IN (4, 5)
 ORDER BY medicine_id;
-- Expected: 50, 50.
