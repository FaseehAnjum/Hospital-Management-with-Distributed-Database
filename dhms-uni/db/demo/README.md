# db/demo/

Five hand-crafted SQL walkthroughs used during the live demo. Each one maps
to one evaluation criterion. Files arrive in Milestones 2-8.

| File                          | Concept                              |
|-------------------------------|--------------------------------------|
| 01_distributed_query.sql      | EXPLAIN VERBOSE on `global_*` views  |
| 02_concurrency.sql            | Two-session `SELECT ... FOR UPDATE`  |
| 03_deadlock.sql               | Buggy vs fixed (ordered locking)     |
| 04_two_phase_commit.sql       | `PREPARE` / `COMMIT PREPARED`        |
| 05_autonomy.sql               | Stop a node; the others still work   |
