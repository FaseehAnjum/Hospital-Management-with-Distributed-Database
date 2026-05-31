package com.dhms.inventory;

import com.dhms.config.PeerDataSourceConfig.PeerInfo;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Map;
import java.util.UUID;

/**
 * M7: Two-Phase Commit service (evaluation criterion #4).
 *
 * Transfers stock of a medicine from this node's branch to a remote branch
 * using Postgres native 2PC:
 *
 *   1. Generate a globally unique transaction ID (gid).
 *   2. On LOCAL  DB: BEGIN, lock row, decrement stock, write audit,
 *      PREPARE TRANSACTION 'gid-local'.
 *   3. On REMOTE DB: BEGIN, lock row, increment stock, write audit,
 *      PREPARE TRANSACTION 'gid-remote'.
 *   4. If both PREPARE succeed  -> COMMIT PREPARED on both.
 *   5. If any PREPARE fails     -> ROLLBACK PREPARED on whichever prepared,
 *                                  ROLLBACK on whichever didn't.
 *
 * This uses RAW JDBC (not Spring @Transactional) because:
 *   - PREPARE TRANSACTION is not supported by Spring's transaction manager.
 *   - After PREPARE, the connection releases the transaction; COMMIT PREPARED
 *     can run on any connection to that database.
 *   - We need explicit control over two independent database connections.
 */
@Service
public class TwoPhaseTransferService {

    private static final Logger log = LoggerFactory.getLogger(TwoPhaseTransferService.class);

    private final DataSource localDs;
    private final Map<Integer, PeerInfo> peerInfoMap;

    @Value("${dhms.node.branch-id:-1}")
    private int localBranchId;

    public TwoPhaseTransferService(DataSource localDs,
                                    Map<Integer, PeerInfo> peerInfoMap) {
        this.localDs = localDs;
        this.peerInfoMap = peerInfoMap;
    }

    /**
     * Executes a cross-node stock transfer using Postgres 2PC.
     *
     * @param targetBranchId the branch receiving the stock
     * @param medicineId     the medicine to transfer
     * @param quantity       units to move
     * @param actor          username for audit_log
     * @param failAfterPrepare if true, simulate a crash after the local
     *                         PREPARE to demonstrate ROLLBACK PREPARED
     */
    public RemoteTransferResult transfer(int targetBranchId, int medicineId,
                                          int quantity, String actor,
                                          boolean failAfterPrepare) {

        if (targetBranchId == localBranchId) {
            throw new IllegalArgumentException(
                "target branch " + targetBranchId + " is the same as local branch; use local-transfer instead");
        }

        PeerInfo peer = peerInfoMap.get(targetBranchId);
        if (peer == null) {
            throw new IllegalArgumentException(
                "no peer configured for branch " + targetBranchId
                + "; available peers: " + peerInfoMap.keySet());
        }

        String gidBase = "xfer-" + UUID.randomUUID().toString().substring(0, 8);
        String gidLocal  = gidBase + "-src";
        String gidRemote = gidBase + "-dst";

        Connection localConn  = null;
        Connection remoteConn = null;
        boolean localPrepared  = false;
        boolean remotePrepared = false;

        try {
            // --- open both connections (auto-commit OFF) ---
            localConn = localDs.getConnection();
            localConn.setAutoCommit(false);

            remoteConn = peer.openConnection();
            // openConnection already sets autoCommit=false

            // M9 hardening: never let a 2PC participant hang forever.
            // If a row is locked by an earlier orphan prepared transaction,
            // we want to fail fast (5 s) with a clear error rather than
            // silently stall the whole demo. Statement timeout is a
            // belt-and-braces upper bound on any single SQL call.
            applyTimeouts(localConn);
            applyTimeouts(remoteConn);

            // --- Phase 1a: LOCAL — decrement stock, write audit ---
            int localStockBefore = lockAndGetStock(localConn, localBranchId, medicineId);
            if (localStockBefore < quantity) {
                throw new InsufficientStockException(
                    "source stock=" + localStockBefore + " < quantity=" + quantity
                    + " (branch=" + localBranchId + " medicine=" + medicineId + ")");
            }
            int localStockAfter = adjustStock(localConn, localBranchId, medicineId, -quantity);
            long localAuditId = writeAudit(localConn, localBranchId, actor,
                "remote-transfer-out",
                String.format("{\"medicine_id\":%d,\"quantity\":%d,\"target_branch\":%d,"
                    + "\"old_stock\":%d,\"new_stock\":%d,\"gid\":\"%s\"}",
                    medicineId, quantity, targetBranchId,
                    localStockBefore, localStockAfter, gidLocal));

            // PREPARE on local
            try (Statement st = localConn.createStatement()) {
                st.execute("PREPARE TRANSACTION '" + gidLocal + "'");
            }
            localPrepared = true;
            log.info("2PC: local PREPARE OK  gid={}", gidLocal);

            // --- simulate crash for demo ---
            if (failAfterPrepare) {
                throw new RuntimeException(
                    "SIMULATED FAILURE after local PREPARE (gid=" + gidLocal
                    + "). This demonstrates ROLLBACK PREPARED recovery.");
            }

            // --- Phase 1b: REMOTE — increment stock, write audit ---
            int remoteStockBefore = lockAndGetStock(remoteConn, targetBranchId, medicineId);
            int remoteStockAfter = adjustStock(remoteConn, targetBranchId, medicineId, +quantity);
            long remoteAuditId = writeAudit(remoteConn, targetBranchId, actor,
                "remote-transfer-in",
                String.format("{\"medicine_id\":%d,\"quantity\":%d,\"source_branch\":%d,"
                    + "\"old_stock\":%d,\"new_stock\":%d,\"gid\":\"%s\"}",
                    medicineId, quantity, localBranchId,
                    remoteStockBefore, remoteStockAfter, gidRemote));

            // PREPARE on remote
            try (Statement st = remoteConn.createStatement()) {
                st.execute("PREPARE TRANSACTION '" + gidRemote + "'");
            }
            remotePrepared = true;
            log.info("2PC: remote PREPARE OK  gid={}", gidRemote);

            // --- Phase 2: COMMIT PREPARED on both ---
            commitPrepared(localConn, gidLocal);
            commitPrepared(remoteConn, gidRemote);
            log.info("2PC: COMMIT PREPARED on both nodes. Transfer complete.");

            return new RemoteTransferResult(
                localBranchId, targetBranchId, medicineId, quantity,
                localStockAfter, remoteStockAfter,
                localAuditId, remoteAuditId, gidBase);

        } catch (Exception ex) {
            // --- Rollback path ---
            log.error("2PC: transfer failed, rolling back. localPrepared={}, remotePrepared={}",
                localPrepared, remotePrepared, ex);
            rollbackSafely(localConn, gidLocal, localPrepared);
            rollbackSafely(remoteConn, gidRemote, remotePrepared);

            if (ex instanceof InsufficientStockException ise) {
                throw ise;
            }
            throw new RuntimeException("2PC transfer failed: " + ex.getMessage(), ex);

        } finally {
            closeQuietly(localConn);
            closeQuietly(remoteConn);
        }
    }

    // ====================================================================
    // Raw JDBC helpers (operate on the given connection, NOT on Spring's
    // transaction manager)
    // ====================================================================

    private int lockAndGetStock(Connection conn, int branchId, int medicineId)
            throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT stock FROM pharmacy_inventory "
                + "WHERE branch_id = ? AND medicine_id = ? FOR UPDATE")) {
            ps.setInt(1, branchId);
            ps.setInt(2, medicineId);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    throw new InsufficientStockException(
                        "no inventory row for branch=" + branchId + " medicine=" + medicineId);
                }
                return rs.getInt("stock");
            }
        }
    }

    private int adjustStock(Connection conn, int branchId, int medicineId, int delta)
            throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "UPDATE pharmacy_inventory SET stock = stock + ?, updated_at = now() "
                + "WHERE branch_id = ? AND medicine_id = ? RETURNING stock")) {
            ps.setInt(1, delta);
            ps.setInt(2, branchId);
            ps.setInt(3, medicineId);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    throw new SQLException(
                        "adjustStock affected 0 rows (branch=" + branchId
                        + ", medicine=" + medicineId + ")");
                }
                return rs.getInt("stock");
            }
        }
    }

    private long writeAudit(Connection conn, int branchId, String actor,
                             String action, String jsonPayload) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO audit_log (branch_id, actor, action, payload) "
                + "VALUES (?, ?, ?, ?::jsonb) RETURNING id")) {
            ps.setInt(1, branchId);
            ps.setString(2, actor);
            ps.setString(3, action);
            ps.setString(4, jsonPayload);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    throw new SQLException("audit_log insert returned no id");
                }
                return rs.getLong("id");
            }
        }
    }

    /**
     * COMMIT PREPARED must run OUTSIDE a transaction block. After
     * PREPARE TRANSACTION the connection has released the prepared txn,
     * but if autoCommit is still false Postgres implicitly starts a new
     * transaction on the next statement — and COMMIT PREPARED refuses
     * to run inside one. Flipping autoCommit to true avoids this.
     */
    private void commitPrepared(Connection conn, String gid) throws SQLException {
        conn.setAutoCommit(true);
        try (Statement st = conn.createStatement()) {
            st.execute("COMMIT PREPARED '" + gid + "'");
        }
    }

    private void rollbackSafely(Connection conn, String gid, boolean wasPrepared) {
        if (conn == null) return;
        try {
            if (wasPrepared) {
                conn.setAutoCommit(true);
                try (Statement st = conn.createStatement()) {
                    st.execute("ROLLBACK PREPARED '" + gid + "'");
                }
                log.info("2PC: ROLLBACK PREPARED gid={}", gid);
            } else {
                conn.rollback();
                log.info("2PC: ROLLBACK (not prepared)");
            }
        } catch (SQLException e) {
            log.warn("2PC: rollback failed for gid={}: {}", gid, e.getMessage());
        }
    }

    /**
     * Apply lock + statement timeouts so a stuck participant fails in
     * seconds, not minutes. Postgres treats SET as transaction-local
     * here because autoCommit is already false.
     */
    private void applyTimeouts(Connection conn) throws SQLException {
        try (Statement st = conn.createStatement()) {
            st.execute("SET LOCAL lock_timeout = '5s'");
            st.execute("SET LOCAL statement_timeout = '10s'");
        }
    }

    private void closeQuietly(Connection conn) {
        if (conn == null) return;
        try {
            conn.close();
        } catch (SQLException e) {
            log.warn("2PC: connection close failed: {}", e.getMessage());
        }
    }
}
