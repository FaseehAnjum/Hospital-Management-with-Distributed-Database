-- db/uni/03_global_views.sql
-- Cluster-wide read views. The Spring Boot backend only ever queries these
-- (location transparency): from its perspective there is just one
-- "global_patients" relation, even though under the hood Postgres fans the
-- query out to two foreign servers and merges the result.
--
-- Three views per the spec (PROJECT_PLAN.md section 4):
--   global_patients
--   global_bills
--   global_inventory
--
-- audit_log is NOT exposed as a global view: each node owns its own audit
-- trail, and that's exactly the point. (You can still join across remote_*
-- schemas in the demo if the professor asks.)
--
-- Same parameterised pattern as 02_fdw_setup.sql: pass -v node=node1|2|3 so
-- the right schema names get unioned in.

\echo
\echo '==> 03_global_views.sql for node = ':node

\if :{?node}
\else
    \echo 'ERROR: this script requires  -v node=node1|node2|node3'
    \q
\endif

SELECT
    (:'node' = 'node1')::text AS is_node1,
    (:'node' = 'node2')::text AS is_node2,
    (:'node' = 'node3')::text AS is_node3
\gset

-- Drop existing views so re-running is idempotent.
DROP VIEW IF EXISTS global_patients;
DROP VIEW IF EXISTS global_bills;
DROP VIEW IF EXISTS global_inventory;

-- ---------------------------------------------------------------------------
-- node1: union LOCAL patients/bills/inventory with the imports from
--        remote_node2.* and remote_node3.*.
-- ---------------------------------------------------------------------------
\if :is_node1
    CREATE VIEW global_patients AS
        SELECT * FROM patients
        UNION ALL SELECT * FROM remote_node2.patients
        UNION ALL SELECT * FROM remote_node3.patients;

    CREATE VIEW global_bills AS
        SELECT * FROM bills
        UNION ALL SELECT * FROM remote_node2.bills
        UNION ALL SELECT * FROM remote_node3.bills;

    CREATE VIEW global_inventory AS
        SELECT * FROM pharmacy_inventory
        UNION ALL SELECT * FROM remote_node2.pharmacy_inventory
        UNION ALL SELECT * FROM remote_node3.pharmacy_inventory;
\endif

-- ---------------------------------------------------------------------------
-- node2: local + remote_node1.* + remote_node3.*
-- ---------------------------------------------------------------------------
\if :is_node2
    CREATE VIEW global_patients AS
        SELECT * FROM patients
        UNION ALL SELECT * FROM remote_node1.patients
        UNION ALL SELECT * FROM remote_node3.patients;

    CREATE VIEW global_bills AS
        SELECT * FROM bills
        UNION ALL SELECT * FROM remote_node1.bills
        UNION ALL SELECT * FROM remote_node3.bills;

    CREATE VIEW global_inventory AS
        SELECT * FROM pharmacy_inventory
        UNION ALL SELECT * FROM remote_node1.pharmacy_inventory
        UNION ALL SELECT * FROM remote_node3.pharmacy_inventory;
\endif

-- ---------------------------------------------------------------------------
-- node3: local + remote_node1.* + remote_node2.*
-- ---------------------------------------------------------------------------
\if :is_node3
    CREATE VIEW global_patients AS
        SELECT * FROM patients
        UNION ALL SELECT * FROM remote_node1.patients
        UNION ALL SELECT * FROM remote_node2.patients;

    CREATE VIEW global_bills AS
        SELECT * FROM bills
        UNION ALL SELECT * FROM remote_node1.bills
        UNION ALL SELECT * FROM remote_node2.bills;

    CREATE VIEW global_inventory AS
        SELECT * FROM pharmacy_inventory
        UNION ALL SELECT * FROM remote_node1.pharmacy_inventory
        UNION ALL SELECT * FROM remote_node2.pharmacy_inventory;
\endif

\echo '==> 03_global_views.sql done for ':node
