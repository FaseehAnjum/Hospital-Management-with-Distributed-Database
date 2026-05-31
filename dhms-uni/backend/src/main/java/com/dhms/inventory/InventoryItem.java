package com.dhms.inventory;

import java.math.BigDecimal;
import java.time.OffsetDateTime;

/**
 * pharmacy_inventory row joined with the corresponding medicines row, so the
 * Pharmacy page can show stock + name + unit price in a single table.
 */
public record InventoryItem(
    long id,
    int branchId,
    int medicineId,
    String medicineName,
    String manufacturer,
    BigDecimal unitPrice,
    int stock,
    OffsetDateTime updatedAt
) {}
