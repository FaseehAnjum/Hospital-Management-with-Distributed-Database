package com.dhms.inventory;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

/**
 * Body for POST /api/inventory/stress-test.
 *
 * attempts     -- total sells to fire (1..1000)
 * parallelism  -- concurrent worker threads (1..64)
 * medicineId   -- the (branch_id implied, medicine_id given) row to hammer
 *
 * The contract caps both knobs server-side anyway -- these are just hints.
 */
public record StressTestRequest(
    @NotNull @Min(1)               Integer medicineId,
    @NotNull @Min(1) @Max(1000)    Integer attempts,
    @NotNull @Min(1) @Max(64)      Integer parallelism
) {}
