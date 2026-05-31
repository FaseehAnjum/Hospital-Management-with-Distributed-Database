package com.dhms.inventory;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

/**
 * Body for POST /api/inventory/local-transfer.
 *
 * Moves `quantity` units FROM one medicine row TO another, BOTH within this
 * node's branch. The branch_id is filled by the controller from
 * dhms.node.branch-id (fragmentation invariant).
 *
 * Distinct fromMedicineId and toMedicineId is required at the validation
 * layer so we never lock the same row twice.
 */
public record TransferRequest(
    @NotNull @Min(1) Integer fromMedicineId,
    @NotNull @Min(1) Integer toMedicineId,
    @NotNull @Min(1) Integer quantity
) {
    @AssertTrue(message = "fromMedicineId must differ from toMedicineId")
    public boolean isDistinct() {
        return fromMedicineId != null && !fromMedicineId.equals(toMedicineId);
    }
}
