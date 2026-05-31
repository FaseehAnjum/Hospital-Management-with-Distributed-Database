-- db/uni/00_extensions.sql
-- Applied to every node by scripts/seed-all.ps1 BEFORE the schema.
--
-- postgres_fdw : the only mechanism by which a DHMS-Uni node ever sees data
--                that lives on another node. The Spring Boot backends never
--                open JDBC connections to remote nodes; all cross-node reads
--                and writes are routed through the local database, which in
--                turn reaches the other nodes' databases via this extension.
--                (Evaluation criterion #1: distributed query processing.)
--
-- pgcrypto    : convenience helpers (gen_random_uuid, crypt) used by the
--               seeds and by the 2PC transfer flow in M7. Bundled with
--               Postgres 15; just needs CREATE EXTENSION.

CREATE EXTENSION IF NOT EXISTS postgres_fdw;
CREATE EXTENSION IF NOT EXISTS pgcrypto;
