package com.dhms.patient;

import jakarta.validation.Valid;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Patient endpoints.
 *
 *   GET  /api/patients                -- this node's local fragment only
 *   GET  /api/patients/{id}           -- local lookup
 *   POST /api/patients                -- create on this node (ADMIN/CASHIER)
 *   GET  /api/patients/by-cnic/{cnic} -- DISTRIBUTED: queries global_patients
 *   GET  /api/patients/global         -- all patients with fault-tolerance fallback (M8)
 */
@RestController
@RequestMapping("/api/patients")
public class PatientController {

    private static final Logger log = LoggerFactory.getLogger(PatientController.class);

    private final PatientRepository repo;

    @Value("${dhms.node.branch-id:-1}")
    private int branchId;

    public PatientController(PatientRepository repo) {
        this.repo = repo;
    }

    @GetMapping
    public List<Patient> listLocal() {
        return repo.findAllLocal();
    }

    @GetMapping("/{id}")
    public ResponseEntity<Patient> byLocalId(@PathVariable("id") long id) {
        return repo.findLocalById(id)
            .map(ResponseEntity::ok)
            .orElse(ResponseEntity.notFound().build());
    }

    @GetMapping("/by-cnic/{cnic}")
    public List<Patient> byCnicGlobal(@PathVariable("cnic") String cnic) {
        return repo.findGlobalByCnic(cnic);
    }

    /**
     * M8: fault-tolerant global patient listing.
     *
     * Tries to read from global_patients (FDW union across all nodes).
     * If one or more peers are down, falls back to local patients only
     * and reports which branches are missing.
     */
    @GetMapping("/global")
    public Map<String, Object> listGlobal() {
        Map<String, Object> body = new LinkedHashMap<>();
        try {
            List<Patient> patients = repo.findAllGlobal();
            body.put("patients", patients);
            body.put("degraded", false);
            body.put("missingBranches", List.of());
        } catch (Exception e) {
            log.warn("Global patient query failed (peer likely down), falling back to local: {}",
                e.getMessage());
            List<Patient> local = repo.findAllLocal();
            body.put("patients", local);
            body.put("degraded", true);
            // We know which branches are missing: all except ours
            List<Integer> missing = List.of(1, 2, 3).stream()
                .filter(b -> b != branchId)
                .toList();
            body.put("missingBranches", missing);
            body.put("error", "One or more peer nodes are unreachable. Showing local data only.");
        }
        return body;
    }

    @PostMapping
    @PreAuthorize("hasAnyRole('ADMIN','CASHIER')")
    @ResponseStatus(HttpStatus.CREATED)
    public Patient create(@Valid @RequestBody PatientCreateRequest req) {
        return repo.createLocal(branchId, req);
    }
}
