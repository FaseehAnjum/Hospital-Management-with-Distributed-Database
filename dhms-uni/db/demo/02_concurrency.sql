-- db/demo/02_concurrency.sql
--
-- TWO-SESSION WALKTHROUGH (run by hand during the live demo).
--
-- This file is NOT loaded by seed-all.ps1. It is a script the presenter
-- copy-pastes into TWO psql sessions side-by-side to show that the row lock
-- on pharmacy_inventory serializes concurrent sells, and that the CHECK
-- (stock >= 0) constraint blocks the underflow even if the lock is skipped.
--
-- Open two psql sessions on the SAME database, e.g.:
--   docker exec -it dhms-pg1 psql -U dhms -d dhms     -- session A
--   docker exec -it dhms-pg1 psql -U dhms -d dhms     -- session B
--
-- The numbered comments below tell you which session to run which step in.
-- Run them in order. Comments marked "watch" are observation steps.
--
-- We pick branch_id = 1 (ISB) and medicine_id = 4 (Ventolin Inhaler) because
-- the seed put it at stock = 40 -- low enough that the demo is interesting,
-- high enough that we have headroom.

-- =========================================================================
-- PART A -- pessimistic locking serializes two concurrent sells
-- =========================================================================

-- ---- step 1 (session A) -----------------------------------------------
-- See the starting stock so the audience knows the baseline.
SELECT id, branch_id, medicine_id, stock
  FROM pharmacy_inventory
 WHERE branch_id = 1 AND medicine_id = 4;

-- ---- step 2 (session A) -----------------------------------------------
-- Open a transaction and grab the row lock.
BEGIN;
SELECT id, stock
  FROM pharmacy_inventory
 WHERE branch_id = 1 AND medicine_id = 4
 FOR UPDATE;
-- The row is now locked. Session A holds it until COMMIT or ROLLBACK.

-- ---- step 3 (session B) -----------------------------------------------
-- Try to take the same lock from another session. This BLOCKS -- the psql
-- prompt will hang until session A finishes. That hanging IS the proof.
BEGIN;
SELECT id, stock
  FROM pharmacy_inventory
 WHERE branch_id = 1 AND medicine_id = 4
 FOR UPDATE;
-- ^ leave it hanging.

-- ---- step 4 (session A, while B is still waiting) ---------------------
-- Show that session B is indeed waiting on session A's lock.
-- (run this from a THIRD session if you want, or skip during demo).
-- SELECT pid, mode, granted, relation::regclass
--   FROM pg_locks
--  WHERE relation = 'pharmacy_inventory'::regclass;

-- ---- step 5 (session A) -----------------------------------------------
UPDATE pharmacy_inventory
   SET stock = stock - 5, updated_at = now()
 WHERE branch_id = 1 AND medicine_id = 4;

INSERT INTO audit_log (branch_id, actor, action, payload)
VALUES (1, 'demo/A', 'sell',
        jsonb_build_object('medicine_id', 4, 'quantity', 5));

COMMIT;
-- The moment A commits, B's SELECT FOR UPDATE returns with the NEW row
-- contents (post-decrement) and B can proceed. The two sells are now
-- serialized -- there is no scenario where they both read the same stock
-- and both decrement.

-- ---- step 6 (session B, now unblocked) --------------------------------
-- Continue B's transaction with whatever quantity it wanted. Even if both
-- sessions tried to sell 38 (more than was originally available), only one
-- of them now sees enough stock; the other will UPDATE to a negative value
-- and Postgres aborts via the CHECK constraint -- see Part B.
UPDATE pharmacy_inventory
   SET stock = stock - 5, updated_at = now()
 WHERE branch_id = 1 AND medicine_id = 4;

INSERT INTO audit_log (branch_id, actor, action, payload)
VALUES (1, 'demo/B', 'sell',
        jsonb_build_object('medicine_id', 4, 'quantity', 5));

COMMIT;

-- ---- step 7 (either session) ------------------------------------------
-- Verify the audit_log captured both sells in order.
SELECT id, branch_id, actor, action, payload, created_at
  FROM audit_log
 WHERE action = 'sell'
   AND payload->>'medicine_id' = '4'
 ORDER BY id DESC
 LIMIT 4;

-- =========================================================================
-- PART B -- CHECK (stock >= 0) is the database-level safety net
-- =========================================================================
-- Even if a buggy code path skips SELECT FOR UPDATE, Postgres still aborts
-- any transaction that would push stock below zero. This guarantees the
-- invariant regardless of application-layer mistakes.

-- Force the row down to a tiny stock so the demo is fast.
BEGIN;
UPDATE pharmacy_inventory
   SET stock = 1, updated_at = now()
 WHERE branch_id = 1 AND medicine_id = 4;
COMMIT;

-- Now try to oversell by a large amount, with no lock. Postgres rejects:
--   ERROR:  new row for relation "pharmacy_inventory" violates check
--           constraint "pharmacy_inventory_stock_check"
UPDATE pharmacy_inventory
   SET stock = stock - 100, updated_at = now()
 WHERE branch_id = 1 AND medicine_id = 4;

-- Confirm stock did NOT change.
SELECT stock FROM pharmacy_inventory
 WHERE branch_id = 1 AND medicine_id = 4;
-- Expected: still 1.
