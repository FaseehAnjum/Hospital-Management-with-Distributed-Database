-- db/uni/02_fdw_setup.sql
-- Wires this node's database to the OTHER two nodes' databases via the
-- postgres_fdw extension. After this file runs, the local Postgres can read
-- (and, inside a 2PC transaction, write) rows that physically live on the
-- other two nodes -- but the local Spring Boot backend still only opens its
-- own JDBC connection. All cross-node traffic flows through the database.
--
-- This is the first ADBMS proof in the project (evaluation criterion #1:
-- distributed query processing).
--
-- The file is parameterised so the SAME script runs on every node:
--
--     psql -v node=node1 -f 02_fdw_setup.sql
--     psql -v node=node2 -f 02_fdw_setup.sql
--     psql -v node=node3 -f 02_fdw_setup.sql
--
-- The host/port values below match docker-compose.uni.yml (dev mode).
-- For demo day on the LAN, replace the four `host '<service>'` literals near
-- the bottom of this file with the LAN IPs from cluster.yml -- nothing else
-- changes.
--
-- The script is idempotent: re-running drops and recreates the foreign
-- servers / mappings / schemas so seed-all.ps1 stays safe to repeat.

\echo
\echo '==> 02_fdw_setup.sql for node = ':node

-- Bail out clearly if the caller forgot the -v node=... argument.
\if :{?node}
\else
    \echo 'ERROR: this script requires  -v node=node1|node2|node3'
    \q
\endif

-- ---------------------------------------------------------------------------
-- Helper booleans so we can branch on node identity below. \gset captures the
-- result of a single-row SELECT into psql variables.
-- ---------------------------------------------------------------------------
SELECT
    (:'node' = 'node1')::text AS is_node1,
    (:'node' = 'node2')::text AS is_node2,
    (:'node' = 'node3')::text AS is_node3
\gset

-- ---------------------------------------------------------------------------
-- 1. Drop any existing FDW state so this script is idempotent.
--    CASCADE removes user mappings, foreign tables and the remote_* schemas.
-- ---------------------------------------------------------------------------
DROP SERVER IF EXISTS node1_srv CASCADE;
DROP SERVER IF EXISTS node2_srv CASCADE;
DROP SERVER IF EXISTS node3_srv CASCADE;

DROP SCHEMA IF EXISTS remote_node1 CASCADE;
DROP SCHEMA IF EXISTS remote_node2 CASCADE;
DROP SCHEMA IF EXISTS remote_node3 CASCADE;

-- ---------------------------------------------------------------------------
-- 2. Create the OTHER two nodes' foreign servers.
--    Each node creates servers for the two nodes that are NOT itself.
--
--    use_remote_estimate = true lets the planner ask the remote for stats
--    (gives better EXPLAIN plans for global_* aggregates).
--
--    fetch_size = 1000 keeps the wire chatty enough to be visible in
--    pg_stat_activity during demos but small enough to stay snappy.
-- ---------------------------------------------------------------------------

\if :is_node1
    CREATE SERVER node2_srv
        FOREIGN DATA WRAPPER postgres_fdw
        OPTIONS (host 'pg2', port '5432', dbname 'dhms',
                 use_remote_estimate 'true', fetch_size '1000');

    CREATE SERVER node3_srv
        FOREIGN DATA WRAPPER postgres_fdw
        OPTIONS (host 'pg3', port '5432', dbname 'dhms',
                 use_remote_estimate 'true', fetch_size '1000');

    CREATE USER MAPPING FOR dhms SERVER node2_srv
        OPTIONS (user 'dhms', password 'dhms');
    CREATE USER MAPPING FOR dhms SERVER node3_srv
        OPTIONS (user 'dhms', password 'dhms');

    CREATE SCHEMA remote_node2;
    CREATE SCHEMA remote_node3;

    -- Pull schema definitions from the remote: postgres_fdw introspects pg_catalog
    -- on the other side and creates matching foreign tables in the local schema.
    IMPORT FOREIGN SCHEMA public
        LIMIT TO (patients, pharmacy_inventory, bills, audit_log)
        FROM SERVER node2_srv INTO remote_node2;

    IMPORT FOREIGN SCHEMA public
        LIMIT TO (patients, pharmacy_inventory, bills, audit_log)
        FROM SERVER node3_srv INTO remote_node3;
\endif

\if :is_node2
    CREATE SERVER node1_srv
        FOREIGN DATA WRAPPER postgres_fdw
        OPTIONS (host 'pg1', port '5432', dbname 'dhms',
                 use_remote_estimate 'true', fetch_size '1000');

    CREATE SERVER node3_srv
        FOREIGN DATA WRAPPER postgres_fdw
        OPTIONS (host 'pg3', port '5432', dbname 'dhms',
                 use_remote_estimate 'true', fetch_size '1000');

    CREATE USER MAPPING FOR dhms SERVER node1_srv
        OPTIONS (user 'dhms', password 'dhms');
    CREATE USER MAPPING FOR dhms SERVER node3_srv
        OPTIONS (user 'dhms', password 'dhms');

    CREATE SCHEMA remote_node1;
    CREATE SCHEMA remote_node3;

    IMPORT FOREIGN SCHEMA public
        LIMIT TO (patients, pharmacy_inventory, bills, audit_log)
        FROM SERVER node1_srv INTO remote_node1;

    IMPORT FOREIGN SCHEMA public
        LIMIT TO (patients, pharmacy_inventory, bills, audit_log)
        FROM SERVER node3_srv INTO remote_node3;
\endif

\if :is_node3
    CREATE SERVER node1_srv
        FOREIGN DATA WRAPPER postgres_fdw
        OPTIONS (host 'pg1', port '5432', dbname 'dhms',
                 use_remote_estimate 'true', fetch_size '1000');

    CREATE SERVER node2_srv
        FOREIGN DATA WRAPPER postgres_fdw
        OPTIONS (host 'pg2', port '5432', dbname 'dhms',
                 use_remote_estimate 'true', fetch_size '1000');

    CREATE USER MAPPING FOR dhms SERVER node1_srv
        OPTIONS (user 'dhms', password 'dhms');
    CREATE USER MAPPING FOR dhms SERVER node2_srv
        OPTIONS (user 'dhms', password 'dhms');

    CREATE SCHEMA remote_node1;
    CREATE SCHEMA remote_node2;

    IMPORT FOREIGN SCHEMA public
        LIMIT TO (patients, pharmacy_inventory, bills, audit_log)
        FROM SERVER node1_srv INTO remote_node1;

    IMPORT FOREIGN SCHEMA public
        LIMIT TO (patients, pharmacy_inventory, bills, audit_log)
        FROM SERVER node2_srv INTO remote_node2;
\endif

\echo '==> 02_fdw_setup.sql done for ':node
