package com.dhms.inventory;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Concurrency-control core (evaluation criterion #2).
 *
 * sell() acquires a row-level lock (SELECT ... FOR UPDATE) on the target
 * inventory row, validates that the stock can absorb the requested quantity,
 * decrements the stock, writes an audit_log entry, and commits -- all in a
 * single transaction. Any concurrent sell on the same row will block until
 * this method returns.
 *
 * The CHECK (stock >= 0) on pharmacy_inventory is the database-side backstop:
 * even if the row lock were skipped, Postgres would still abort an
 * underflowing transaction.
 *
 * stressTest() exists so the demo can fire many parallel sells from one
 * button click and prove the serialization holds at scale.
 */
@Service
public class InventoryService {

    private static final Logger log = LoggerFactory.getLogger(InventoryService.class);

    private final InventoryRepository repo;

    /**
     * Spring proxy of THIS service. Used inside stressTest() so each parallel
     * sell goes through the AOP transaction interceptor (otherwise calling
     * this.sell(...) bypasses the proxy and the @Transactional annotation is
     * silently ignored, breaking the row-lock proof).
     *
     * @Lazy avoids a circular-init error during bean construction.
     */
    private final InventoryService self;

    public InventoryService(InventoryRepository repo,
                            @Lazy @Autowired InventoryService self) {
        this.repo = repo;
        this.self = self;
    }

    /**
     * Sells `quantity` units of `medicineId` from `branchId`.
     *
     * Propagation.REQUIRES_NEW   -- each sell is its own transaction, so the
     *                              stress-test loop can run sells concurrently
     *                              without sharing a transaction context.
     * Isolation.READ_COMMITTED   -- Postgres default; SELECT FOR UPDATE works
     *                              correctly at this level (we don't need
     *                              SERIALIZABLE for row-locked single-row
     *                              decrement).
     * rollbackFor = Throwable    -- ensure InsufficientStockException (which
     *                              extends RuntimeException) rolls back, but
     *                              also any unexpected error path.
     */
    @Transactional(
        propagation = Propagation.REQUIRES_NEW,
        isolation   = Isolation.READ_COMMITTED,
        rollbackFor = Throwable.class
    )
    public SellResult sell(int branchId, String actor, SellRequest req) {
        Integer currentStock = repo.lockRowAndGetStock(branchId, req.medicineId())
            .orElseThrow(() -> new InsufficientStockException(
                "no inventory row for branch=" + branchId + " medicine=" + req.medicineId()));

        if (currentStock < req.quantity()) {
            throw new InsufficientStockException(
                "stock=" + currentStock + " < quantity=" + req.quantity()
                + " (branch=" + branchId + " medicine=" + req.medicineId() + ")");
        }

        int newStock = repo.decrementStock(branchId, req.medicineId(), req.quantity());

        String payload = String.format(
            "{\"medicine_id\":%d,\"quantity\":%d,\"old_stock\":%d,\"new_stock\":%d}",
            req.medicineId(), req.quantity(), currentStock, newStock);

        long auditId = repo.writeAudit(branchId, actor, "sell", payload);

        return new SellResult(branchId, req.medicineId(), req.quantity(), newStock, auditId);
    }

    /**
     * Fires `attempts` sells of one unit each, concurrently, against the same
     * (branch, medicine) row. Returns a summary so the UI can display
     * successes vs rejections vs final stock.
     *
     * The point of this method is to PROVE that the row lock + CHECK constraint
     * cooperate to keep stock from ever going negative under contention. We
     * deliberately allow individual attempts to fail (via
     * InsufficientStockException once stock hits 0) -- those rejections are
     * the textbook proof of correctness, not bugs.
     */
    public StressTestResult stressTest(int branchId, String actor, StressTestRequest req) {
        int parallelism = Math.max(1, Math.min(req.parallelism(), 64));
        int attempts = Math.max(1, Math.min(req.attempts(), 1000));

        ExecutorService pool = Executors.newFixedThreadPool(parallelism);
        AtomicInteger successes = new AtomicInteger(0);
        AtomicInteger rejections = new AtomicInteger(0);
        AtomicInteger errors = new AtomicInteger(0);

        long startNs = System.nanoTime();

        List<CompletableFuture<Void>> futures = new ArrayList<>(attempts);
        for (int i = 0; i < attempts; i++) {
            futures.add(CompletableFuture.runAsync(() -> {
                try {
                    // self.sell(...) goes through the Spring AOP proxy so the
                    // @Transactional on sell() actually creates a new
                    // transaction. A bare sell(...) call would bypass the
                    // proxy and break the row-lock proof.
                    self.sell(branchId, actor + "/stress", new SellRequest(req.medicineId(), 1));
                    successes.incrementAndGet();
                } catch (InsufficientStockException ex) {
                    rejections.incrementAndGet();
                } catch (Throwable t) {
                    log.warn("stress-test attempt errored", t);
                    errors.incrementAndGet();
                }
            }, pool));
        }

        CompletableFuture.allOf(futures.toArray(new CompletableFuture[0])).join();
        pool.shutdown();
        try {
            pool.awaitTermination(5, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }

        long durationMs = (System.nanoTime() - startNs) / 1_000_000L;

        // Read final stock OUTSIDE the stress loop so we observe the post-
        // contention truth. Use lockRowAndGetStock under a fresh tiny txn for
        // simplicity; this returns the committed value.
        int finalStock = repo.lockRowAndGetStock(branchId, req.medicineId())
            .orElse(-1);  // -1 => row vanished, shouldn't happen

        return new StressTestResult(
            branchId,
            req.medicineId(),
            attempts,
            parallelism,
            successes.get(),
            rejections.get(),
            errors.get(),
            finalStock,
            durationMs
        );
    }

    // ====================================================================
    // M6 -- Deadlock prevention via canonical lock ordering
    // ====================================================================

    /**
     * Move `quantity` units from one medicine row to another, BOTH within
     * this node's branch.
     *
     * Deadlock prevention: we always acquire the two SELECT FOR UPDATE locks
     * in ascending medicine_id order, regardless of whether the caller asked
     * for FROM->TO or TO->FROM. Two concurrent transfers covering the same
     * pair of rows therefore both grab min(id) first, so one blocks the
     * other -- no cycle in the wait-for graph.
     *
     * The CHECK (stock >= 0) constraint still backs us up if the FROM row
     * has insufficient stock.
     */
    @Transactional(
        propagation = Propagation.REQUIRES_NEW,
        isolation   = Isolation.READ_COMMITTED,
        rollbackFor = Throwable.class
    )
    public TransferResult localTransfer(int branchId, String actor, TransferRequest req) {
        int from = req.fromMedicineId();
        int to   = req.toMedicineId();
        int qty  = req.quantity();

        // Canonical order: lock the row with the smaller medicine_id FIRST.
        int firstId  = Math.min(from, to);
        int secondId = Math.max(from, to);

        Integer firstStock = repo.lockRowAndGetStock(branchId, firstId)
            .orElseThrow(() -> new InsufficientStockException(
                "no inventory row for branch=" + branchId + " medicine=" + firstId));

        Integer secondStock = repo.lockRowAndGetStock(branchId, secondId)
            .orElseThrow(() -> new InsufficientStockException(
                "no inventory row for branch=" + branchId + " medicine=" + secondId));

        // Map firstId/secondId back to from/to for the stock check.
        int fromStock = (from == firstId) ? firstStock : secondStock;
        if (fromStock < qty) {
            throw new InsufficientStockException(
                "fromStock=" + fromStock + " < quantity=" + qty
                + " (branch=" + branchId + " from=" + from + ")");
        }

        int fromAfter = repo.adjustStock(branchId, from, -qty);
        int toAfter   = repo.adjustStock(branchId, to,   +qty);

        String payload = String.format(
            "{\"from_medicine_id\":%d,\"to_medicine_id\":%d,\"quantity\":%d," +
            "\"from_stock_after\":%d,\"to_stock_after\":%d}",
            from, to, qty, fromAfter, toAfter);

        long auditId = repo.writeAudit(branchId, actor, "local-transfer", payload);

        return new TransferResult(branchId, from, to, qty, fromAfter, toAfter, auditId);
    }

    /**
     * Fires `attempts` parallel local transfers, each task picking
     * medicineA->medicineB or medicineB->medicineA at random with quantity 1.
     *
     * If the canonical lock ordering is correct, deadlocks should be ZERO.
     * Postgres reports deadlock_detected with SQLState 40P01; we count those
     * separately from regular insufficient-stock rejections.
     *
     * Mass-conservation invariant:
     *   stockA + stockB at the end == stockA + stockB at the start.
     */
    public DeadlockStressResult deadlockStress(int branchId, String actor, DeadlockStressRequest req) {
        int parallelism = Math.max(1, Math.min(req.parallelism(), 64));
        int attempts    = Math.max(1, Math.min(req.attempts(), 1000));

        int initialA = repo.lockRowAndGetStock(branchId, req.medicineIdA()).orElse(-1);
        int initialB = repo.lockRowAndGetStock(branchId, req.medicineIdB()).orElse(-1);

        ExecutorService pool = Executors.newFixedThreadPool(parallelism);
        AtomicInteger successes  = new AtomicInteger(0);
        AtomicInteger rejections = new AtomicInteger(0);
        AtomicInteger deadlocks  = new AtomicInteger(0);
        AtomicInteger errors     = new AtomicInteger(0);

        long startNs = System.nanoTime();

        List<CompletableFuture<Void>> futures = new ArrayList<>(attempts);
        for (int i = 0; i < attempts; i++) {
            futures.add(CompletableFuture.runAsync(() -> {
                boolean aToB = ThreadLocalRandom.current().nextBoolean();
                int from = aToB ? req.medicineIdA() : req.medicineIdB();
                int to   = aToB ? req.medicineIdB() : req.medicineIdA();
                try {
                    self.localTransfer(branchId, actor + "/dlock",
                        new TransferRequest(from, to, 1));
                    successes.incrementAndGet();
                } catch (InsufficientStockException ex) {
                    rejections.incrementAndGet();
                } catch (Throwable t) {
                    if (isDeadlock(t)) {
                        deadlocks.incrementAndGet();
                    } else {
                        log.warn("deadlock-stress attempt errored", t);
                        errors.incrementAndGet();
                    }
                }
            }, pool));
        }

        CompletableFuture.allOf(futures.toArray(new CompletableFuture[0])).join();
        pool.shutdown();
        try {
            pool.awaitTermination(5, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }

        long durationMs = (System.nanoTime() - startNs) / 1_000_000L;

        int finalA = repo.lockRowAndGetStock(branchId, req.medicineIdA()).orElse(-1);
        int finalB = repo.lockRowAndGetStock(branchId, req.medicineIdB()).orElse(-1);

        return new DeadlockStressResult(
            branchId,
            req.medicineIdA(), req.medicineIdB(),
            attempts, parallelism,
            successes.get(), rejections.get(), deadlocks.get(), errors.get(),
            initialA, initialB,
            finalA, finalB,
            durationMs
        );
    }

    /**
     * Walks the cause chain looking for SQLState 40P01 (deadlock_detected).
     * Necessary because Spring wraps the JDBC SQLException in a
     * DataAccessException whose top-level message often hides the SQLState.
     */
    private static boolean isDeadlock(Throwable t) {
        for (Throwable c = t; c != null; c = c.getCause()) {
            if (c instanceof SQLException sqle && "40P01".equals(sqle.getSQLState())) {
                return true;
            }
        }
        return false;
    }
}
