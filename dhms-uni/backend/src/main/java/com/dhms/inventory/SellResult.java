package com.dhms.inventory;

/**
 * Response from a successful sell. Echoes back the new stock so the UI can
 * update without a full re-fetch, and includes the audit_log id so the
 * professor can correlate the row in the table.
 */
public record SellResult(
    int branchId,
    int medicineId,
    int quantity,
    int newStock,
    long auditId
) {}
