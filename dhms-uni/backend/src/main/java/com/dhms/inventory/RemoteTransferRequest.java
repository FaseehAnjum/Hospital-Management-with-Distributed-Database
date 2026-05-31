package com.dhms.inventory;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

/**
 * Body for POST /api/inventory/remote-transfer (M7: 2PC).
 *
 * Moves `quantity` units of `medicineId` FROM this node's branch TO the
 * target branch (which lives on a different node). The source branchId is
 * pinned by the controller from dhms.node.branch-id.
 */
public record RemoteTransferRequest(
    @NotNull @Min(1) Integer targetBranchId,
    @NotNull @Min(1) Integer medicineId,
    @NotNull @Min(1) Integer quantity
) {}
