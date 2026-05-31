package com.dhms.inventory;

/**
 * Summary returned to the UI after a deadlock-stress run.
 *
 * Invariants for criterion #3:
 *   deadlocks == 0   (canonical lock ordering forbids the cycle)
 *   stockA + stockB == initialA + initialB    (mass conservation)
 *
 * If `deadlocks > 0` the UI flags the run as a failure.
 */
public record DeadlockStressResult(
    int branchId,
    int medicineIdA,
    int medicineIdB,
    int attempts,
    int parallelism,
    int successes,
    int rejections,
    int deadlocks,
    int errors,
    int initialStockA,
    int initialStockB,
    int finalStockA,
    int finalStockB,
    long durationMs
) {}
