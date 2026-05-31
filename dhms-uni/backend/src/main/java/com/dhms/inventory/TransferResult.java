package com.dhms.inventory;

public record TransferResult(
    int branchId,
    int fromMedicineId,
    int toMedicineId,
    int quantity,
    int fromStockAfter,
    int toStockAfter,
    long auditId
) {}
