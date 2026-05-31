package com.dhms.inventory;

import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Inventory endpoints.
 *
 *   GET  /api/inventory                   -- this node's stock per medicine
 *   POST /api/inventory/sell              -- concurrency-controlled decrement
 *   POST /api/inventory/stress-test       -- N parallel sells, returns summary
 *   POST /api/inventory/local-transfer    -- deadlock-safe local transfer (M6)
 *   POST /api/inventory/deadlock-stress   -- deadlock stress test (M6)
 *   POST /api/inventory/remote-transfer   -- cross-node 2PC transfer (M7)
 *
 * Sell + stress-test require ADMIN or CASHIER role. branchId is always
 * pinned to this node (fragmentation invariant).
 */
@RestController
@RequestMapping("/api/inventory")
public class InventoryController {

    private final InventoryService service;
    private final InventoryRepository repo;
    private final TwoPhaseTransferService twoPhaseService;

    @Value("${dhms.node.branch-id:-1}")
    private int branchId;

    public InventoryController(InventoryService service,
                               InventoryRepository repo,
                               TwoPhaseTransferService twoPhaseService) {
        this.service = service;
        this.repo = repo;
        this.twoPhaseService = twoPhaseService;
    }

    @GetMapping
    public List<InventoryItem> list() {
        return repo.findAllLocal();
    }

    @PostMapping("/sell")
    @PreAuthorize("hasAnyRole('ADMIN','CASHIER')")
    public SellResult sell(@Valid @RequestBody SellRequest req, Authentication auth) {
        return service.sell(branchId, auth.getName(), req);
    }

    @PostMapping("/stress-test")
    @PreAuthorize("hasAnyRole('ADMIN','CASHIER')")
    @ResponseStatus(HttpStatus.OK)
    public StressTestResult stressTest(@Valid @RequestBody StressTestRequest req, Authentication auth) {
        return service.stressTest(branchId, auth.getName(), req);
    }

    /**
     * Local transfer between two medicines on this branch (deadlock-prevention
     * proof: the two SELECT FOR UPDATE locks are always taken in canonical
     * (medicine_id ascending) order so the wait-for graph cannot cycle).
     */
    @PostMapping("/local-transfer")
    @PreAuthorize("hasAnyRole('ADMIN','CASHIER')")
    public TransferResult localTransfer(@Valid @RequestBody TransferRequest req, Authentication auth) {
        return service.localTransfer(branchId, auth.getName(), req);
    }

    /**
     * Fires N parallel transfers between the same pair of rows, randomly
     * direction-swapped, to demonstrate that the canonical lock order makes
     * deadlocks impossible.
     */
    @PostMapping("/deadlock-stress")
    @PreAuthorize("hasAnyRole('ADMIN','CASHIER')")
    @ResponseStatus(HttpStatus.OK)
    public DeadlockStressResult deadlockStress(@Valid @RequestBody DeadlockStressRequest req, Authentication auth) {
        return service.deadlockStress(branchId, auth.getName(), req);
    }

    /**
     * Cross-node stock transfer using Postgres native 2PC (PREPARE TRANSACTION /
     * COMMIT PREPARED). Moves stock from this branch to the target branch
     * atomically on both nodes.
     *
     * Pass ?failAfterPrepare=true to simulate a crash between PREPARE and
     * COMMIT, demonstrating the ROLLBACK PREPARED recovery path.
     */
    @PostMapping("/remote-transfer")
    @PreAuthorize("hasAnyRole('ADMIN','CASHIER')")
    public RemoteTransferResult remoteTransfer(
            @Valid @RequestBody RemoteTransferRequest req,
            @RequestParam(name = "failAfterPrepare", defaultValue = "false") boolean failAfterPrepare,
            Authentication auth) {
        return twoPhaseService.transfer(
            req.targetBranchId(), req.medicineId(), req.quantity(),
            auth.getName(), failAfterPrepare);
    }
}
