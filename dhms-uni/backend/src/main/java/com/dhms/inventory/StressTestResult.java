package com.dhms.inventory;

/**
 * Summary returned to the UI after a stress test.
 *
 * Invariant for criterion #2:
 *   successes <= initial_stock
 *   final_stock = max(0, initial_stock - successes)
 *   final_stock >= 0   (always, regardless of attempts/parallelism)
 *
 * The frontend displays these so the professor can verify the invariant
 * holds at a glance.
 */
public record StressTestResult(
    int branchId,
    int medicineId,
    int attempts,
    int parallelism,
    int successes,
    int rejections,
    int errors,
    int finalStock,
    long durationMs
) {}
