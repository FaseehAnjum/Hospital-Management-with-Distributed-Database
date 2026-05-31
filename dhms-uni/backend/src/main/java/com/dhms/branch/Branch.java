package com.dhms.branch;

import java.time.OffsetDateTime;

/**
 * Replicated reference data: identical on every node.
 * Maps directly to the `branches` table.
 */
public record Branch(
    int branchId,
    String code,
    String city,
    String name,
    OffsetDateTime createdAt
) {}
