package com.dhms.inventory;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

/**
 * Body for POST /api/inventory/sell.
 *
 * branch_id is NOT accepted from the client. A node only ever sells stock
 * from its OWN branch (fragmentation invariant); the controller fills
 * branchId from dhms.node.branch-id.
 */
public record SellRequest(
    @NotNull @Min(1) Integer medicineId,
    @NotNull @Min(1) Integer quantity
) {}
