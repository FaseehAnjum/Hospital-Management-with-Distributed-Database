-- db/demo/05_autonomy.sql
-- Site autonomy and fault tolerance walkthrough.
--
-- Evaluation criterion #5: one node goes down, the others keep serving
-- local queries. Global queries degrade gracefully.
--
-- Prerequisites:
--   - All 3 nodes running and seeded.
--   - Backend running on node1 (port 8080).

-- ============================================================================
-- PART A: Verify all nodes are healthy
-- ============================================================================

-- From PowerShell:
-- $h = @{ Authorization = 'Basic ' + [Convert]::ToBase64String([Text.Encoding]::UTF8.GetBytes('admin:admin123')); 'Content-Type' = 'application/json' }
-- Invoke-RestMethod -Uri 'http://localhost:8080/api/cluster/nodes' -Headers $h
-- Expected: all 3 nodes show status=UP

-- From psql on pg1, verify global view works:
SELECT branch_id, count(*) FROM global_patients GROUP BY branch_id ORDER BY 1;
-- Expected: 3 rows, one per branch

-- ============================================================================
-- PART B: Stop one node and observe degradation
-- ============================================================================

-- From PowerShell:
-- docker stop dhms-pg3

-- Wait 5 seconds, then check health:
-- Invoke-RestMethod -Uri 'http://localhost:8080/api/cluster/nodes' -Headers $h
-- Expected: node1=UP, node2=UP, node3=DOWN

-- Try the fault-tolerant global patient endpoint:
-- Invoke-RestMethod -Uri 'http://localhost:8080/api/patients/global' -Headers $h
-- Expected: degraded=true, missingBranches=[3], patients from branches 1+2 only

-- Local queries on node1 still work fine:
-- Invoke-RestMethod -Uri 'http://localhost:8080/api/patients' -Headers $h
-- Expected: all branch-1 patients returned normally

-- Local inventory operations still work:
-- Invoke-RestMethod -Uri 'http://localhost:8080/api/inventory' -Headers $h
-- Expected: branch-1 inventory returned normally

-- The global view query will fail:
-- (from psql on pg1)
SELECT * FROM global_patients;
-- Expected: ERROR: could not connect to server "node3" (or similar)
-- This is EXPECTED behavior: the raw global view doesn't have fallback.
-- The application layer (/api/patients/global) handles the fallback.

-- ============================================================================
-- PART C: Restart the node and observe recovery
-- ============================================================================

-- From PowerShell:
-- docker start dhms-pg3
-- Start-Sleep 10

-- Check health again:
-- Invoke-RestMethod -Uri 'http://localhost:8080/api/cluster/nodes' -Headers $h
-- Expected: all 3 nodes show status=UP

-- Global patients are fully available again:
-- Invoke-RestMethod -Uri 'http://localhost:8080/api/patients/global' -Headers $h
-- Expected: degraded=false, all branches present

-- Global view also works:
SELECT branch_id, count(*) FROM global_patients GROUP BY branch_id ORDER BY 1;
-- Expected: 3 rows again

-- ============================================================================
-- PART D: Prove site autonomy (each node is self-contained)
-- ============================================================================

-- Key point: each node has its OWN Postgres, backend, and frontend.
-- Stopping one node does NOT affect the other nodes' local operations.

-- While pg3 is stopped:
-- 1. Node1 can still sell medicine from its inventory
-- 2. Node1 can still create patients for its branch
-- 3. Node1 can still view its local audit_log
-- 4. Node2 (if backend is running) can do all the same for its branch

-- The ONLY thing that fails is cross-node queries that touch the down node.
-- This is the textbook definition of site autonomy.
