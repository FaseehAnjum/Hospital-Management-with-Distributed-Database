# db/uni/

Cluster-wide SQL. Applied by `scripts/seed-all.ps1` to every node.

Files arrive in Milestones 1-2 (see `PROJECT_PLAN.md`):

| File                  | Milestone | Purpose                                                |
|-----------------------|-----------|--------------------------------------------------------|
| 00_extensions.sql     | M1        | `CREATE EXTENSION postgres_fdw`, `pgcrypto`            |
| 01_schema.sql         | M1        | 6 tables + indexes + `CHECK (stock >= 0)`              |
| 02_fdw_setup.sql      | M2        | SERVER, USER MAPPING, IMPORT FOREIGN SCHEMA            |
| 03_global_views.sql   | M2        | `global_patients`, `global_bills`, `global_inventory`  |
| 04_seed_node1.sql     | M1        | ISB rows only                                          |
| 04_seed_node2.sql     | M1        | LHR rows only                                          |
| 04_seed_node3.sql     | M1        | KHI rows only                                          |
