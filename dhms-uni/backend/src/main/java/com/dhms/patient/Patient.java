package com.dhms.patient;

import java.time.LocalDate;
import java.time.OffsetDateTime;

/**
 * One row of either `patients` (local, fragmented) or `global_patients`
 * (cross-node union view -- same column shape, that's the whole point of
 * location transparency).
 *
 * The (branchId, id) pair is globally unique across the cluster; `id` alone
 * is unique only within a node.
 */
public record Patient(
    long id,
    int branchId,
    String cnic,
    String fullName,
    LocalDate dob,
    String gender,
    String contact,
    OffsetDateTime createdAt
) {}
