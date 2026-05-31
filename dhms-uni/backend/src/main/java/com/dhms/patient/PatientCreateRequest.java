package com.dhms.patient;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.time.LocalDate;

/**
 * Body for POST /api/patients. branch_id is NOT accepted from the client:
 * a node only ever creates patients under its OWN branch (fragmentation
 * invariant). The controller fills branch_id from dhms.node.branch-id.
 */
public record PatientCreateRequest(
    @NotBlank @Pattern(regexp = "^[0-9]{5}-[0-9]{7}-[0-9]$",
                       message = "CNIC must be in NNNNN-NNNNNNN-N format")
    String cnic,

    @NotBlank @Size(max = 128)
    String fullName,

    LocalDate dob,

    @Pattern(regexp = "^[MFO]$", message = "gender must be M, F, or O")
    String gender,

    @Size(max = 32)
    String contact
) {}
