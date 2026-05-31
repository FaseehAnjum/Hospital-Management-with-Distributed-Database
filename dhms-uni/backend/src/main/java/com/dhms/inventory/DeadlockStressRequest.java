package com.dhms.inventory;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

/**
 * Body for POST /api/inventory/deadlock-stress.
 *
 * Fires `attempts` parallel transfers between medicineA and medicineB on
 * THIS branch. Each task picks A->B or B->A at random, quantity 1. With
 * canonical lock ordering (medicine_id ascending) no deadlock can ever
 * occur even at high parallelism. The endpoint reports successes,
 * deadlock victims (40001), other errors, and the final stocks of both
 * rows so the invariant
 *
 *     stockA + stockB  ==  initialA + initialB     (conservation of mass)
 *
 * is visible at a glance.
 */
public record DeadlockStressRequest(
    @NotNull @Min(1)               Integer medicineIdA,
    @NotNull @Min(1)               Integer medicineIdB,
    @NotNull @Min(1) @Max(1000)    Integer attempts,
    @NotNull @Min(1) @Max(64)      Integer parallelism
) {
    @AssertTrue(message = "medicineIdA must differ from medicineIdB")
    public boolean isDistinct() {
        return medicineIdA != null && !medicineIdA.equals(medicineIdB);
    }
}
