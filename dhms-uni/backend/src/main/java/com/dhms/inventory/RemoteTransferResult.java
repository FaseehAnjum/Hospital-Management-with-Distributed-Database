package com.dhms.inventory;

/**
 * Response for POST /api/inventory/remote-transfer (M7: 2PC).
 *
 * Echoes both branches' final stocks and audit IDs so the UI can confirm
 * the atomic commit happened on both nodes. The gid field exposes the
 * Postgres prepared-transaction identifier used during the 2PC protocol,
 * which the Cluster page can cross-reference against pg_prepared_xacts
 * if the demo pauses between PREPARE and COMMIT.
 */
public record RemoteTransferResult(
    int sourceBranchId,
    int targetBranchId,
    int medicineId,
    int quantity,
    int sourceStockAfter,
    int targetStockAfter,
    long sourceAuditId,
    long targetAuditId,
    String gid
) {}
