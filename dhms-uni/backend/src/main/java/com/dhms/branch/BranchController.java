package com.dhms.branch;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Reads the local copy of `branches` (replicated on every node) -- so the
 * Cluster page on any node lists all three branches without ever touching
 * the network.
 */
@RestController
@RequestMapping("/api/branches")
public class BranchController {

    private final BranchRepository repo;

    public BranchController(BranchRepository repo) {
        this.repo = repo;
    }

    @GetMapping
    public List<Branch> list() {
        return repo.findAll();
    }

    @GetMapping("/{id}")
    public ResponseEntity<Branch> byId(@PathVariable("id") int id) {
        return repo.findById(id)
            .map(ResponseEntity::ok)
            .orElse(ResponseEntity.notFound().build());
    }
}
