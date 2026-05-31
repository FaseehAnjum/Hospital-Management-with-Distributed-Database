package com.dhms.inventory;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

/**
 * All inventory SQL is hand-written. Two reasons:
 *   - SELECT ... FOR UPDATE has no clean equivalent in JPA without lock hints,
 *     and the row lock here IS the concurrency-control proof.
 *   - The professor needs to read the SQL and see the lock acquisition
 *     happening exactly once per transaction.
 *
 * IMPORTANT: lockRow / decrementStock are intended to be called from inside
 * a Spring-managed transaction (see InventoryService.sell). Calling them
 * outside one does NOT acquire a row lock that survives the call -- the
 * implicit transaction starts and commits per statement.
 */
@Repository
public class InventoryRepository {

    private final JdbcTemplate jdbc;

    public InventoryRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private static final String JOIN_COLS =
        "i.id, i.branch_id, i.medicine_id, m.name AS medicine_name, m.manufacturer, m.unit_price, i.stock, i.updated_at";

    private static final RowMapper<InventoryItem> ITEM_MAPPER = (ResultSet rs, int n) -> new InventoryItem(
        rs.getLong("id"),
        rs.getInt("branch_id"),
        rs.getInt("medicine_id"),
        rs.getString("medicine_name"),
        rs.getString("manufacturer"),
        rs.getBigDecimal("unit_price"),
        rs.getInt("stock"),
        rs.getObject("updated_at", OffsetDateTime.class)
    );

    public List<InventoryItem> findAllLocal() {
        return jdbc.query(
            "SELECT " + JOIN_COLS +
            "  FROM pharmacy_inventory i " +
            "  JOIN medicines m ON m.medicine_id = i.medicine_id " +
            " ORDER BY i.medicine_id",
            ITEM_MAPPER);
    }

    /**
     * Acquires a ROW-EXCLUSIVE lock on the (branch_id, medicine_id) inventory
     * row and returns its current stock. Subsequent transactions hitting the
     * same row will block until this transaction commits / rolls back.
     *
     * Returns Optional.empty() if no such row exists (e.g. medicine not stocked
     * at this branch).
     */
    public Optional<Integer> lockRowAndGetStock(int branchId, int medicineId) {
        return jdbc.query(
            "SELECT stock FROM pharmacy_inventory " +
            " WHERE branch_id = ? AND medicine_id = ? " +
            " FOR UPDATE",
            (rs, n) -> rs.getInt("stock"),
            branchId, medicineId
        ).stream().findFirst();
    }

    /**
     * Decrements stock on the row identified by (branch_id, medicine_id).
     * Returns the NEW stock value (post-update).
     *
     * Relies on:
     *   (a) the caller having already locked the row via lockRowAndGetStock,
     *   (b) CHECK (stock >= 0) on the table as a final database-level safety
     *       net -- any path that forgets the lock still cannot oversell.
     */
    public int decrementStock(int branchId, int medicineId, int delta) {
        Integer newStock = jdbc.queryForObject(
            "UPDATE pharmacy_inventory " +
            "   SET stock = stock - ?, updated_at = now() " +
            " WHERE branch_id = ? AND medicine_id = ? " +
            " RETURNING stock",
            Integer.class,
            delta, branchId, medicineId);
        if (newStock == null) {
            throw new IllegalStateException(
                "decrementStock affected 0 rows (branch=" + branchId + ", medicine=" + medicineId + ")");
        }
        return newStock;
    }

    /**
     * Adds `delta` (signed) to the stock on the row identified by
     * (branch_id, medicine_id). Use a positive delta for receive / inbound
     * transfer, negative for outbound. Returns the new stock.
     *
     * Same database safety net as decrementStock: CHECK (stock >= 0) makes
     * any path that would drive stock below zero abort.
     */
    public int adjustStock(int branchId, int medicineId, int delta) {
        Integer newStock = jdbc.queryForObject(
            "UPDATE pharmacy_inventory " +
            "   SET stock = stock + ?, updated_at = now() " +
            " WHERE branch_id = ? AND medicine_id = ? " +
            " RETURNING stock",
            Integer.class,
            delta, branchId, medicineId);
        if (newStock == null) {
            throw new IllegalStateException(
                "adjustStock affected 0 rows (branch=" + branchId + ", medicine=" + medicineId + ")");
        }
        return newStock;
    }

    /**
     * Writes one row to audit_log inside the SAME transaction as the sell.
     * Returns the new audit row's id so we can echo it to the API caller.
     */
    public long writeAudit(int branchId, String actor, String action, String jsonbPayload) {
        Long id = jdbc.queryForObject(
            "INSERT INTO audit_log (branch_id, actor, action, payload) " +
            "VALUES (?, ?, ?, ?::jsonb) RETURNING id",
            Long.class,
            branchId, actor, action, jsonbPayload);
        if (id == null) {
            throw new IllegalStateException("audit_log insert returned null id");
        }
        return id;
    }
}
