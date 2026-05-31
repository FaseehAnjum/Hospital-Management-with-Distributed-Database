package com.dhms.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.Properties;

/**
 * M7: exposes peer database connection info so TwoPhaseTransferService can
 * open raw JDBC connections to other nodes for 2PC.
 *
 * We deliberately do NOT use a connection pool for peer connections because:
 *   - 2PC requires manual transaction control (BEGIN / PREPARE TRANSACTION /
 *     COMMIT PREPARED) which doesn't map cleanly to pooled connections.
 *   - After PREPARE TRANSACTION the connection releases ownership of the
 *     prepared txn; COMMIT PREPARED can run on any connection.
 *   - The traffic volume is low (demo-grade, not production).
 *
 * Properties expected per peer:
 *   dhms.peer.{branchId}.url=jdbc:postgresql://host:port/dbname
 *   dhms.peer.{branchId}.username=dhms
 *   dhms.peer.{branchId}.password=dhms
 */
@Configuration
public class PeerDataSourceConfig {

    private static final Logger log = LoggerFactory.getLogger(PeerDataSourceConfig.class);

    @Value("${dhms.node.branch-id:-1}")
    private int localBranchId;

    // Peer 1
    @Value("${dhms.peer.1.url:}")
    private String peer1Url;
    @Value("${dhms.peer.1.username:dhms}")
    private String peer1User;
    @Value("${dhms.peer.1.password:dhms}")
    private String peer1Pass;

    // Peer 2
    @Value("${dhms.peer.2.url:}")
    private String peer2Url;
    @Value("${dhms.peer.2.username:dhms}")
    private String peer2User;
    @Value("${dhms.peer.2.password:dhms}")
    private String peer2Pass;

    // Peer 3
    @Value("${dhms.peer.3.url:}")
    private String peer3Url;
    @Value("${dhms.peer.3.username:dhms}")
    private String peer3User;
    @Value("${dhms.peer.3.password:dhms}")
    private String peer3Pass;

    /**
     * Returns an unmodifiable map of branchId to PeerInfo for every configured
     * peer (i.e. every branch that is NOT this node's own branch).
     */
    @Bean
    public Map<Integer, PeerInfo> peerInfoMap() {
        Map<Integer, PeerInfo> map = new HashMap<>();
        addIfConfigured(map, 1, peer1Url, peer1User, peer1Pass);
        addIfConfigured(map, 2, peer2Url, peer2User, peer2Pass);
        addIfConfigured(map, 3, peer3Url, peer3User, peer3Pass);
        // Don't expose self as a peer
        map.remove(localBranchId);
        log.info("Peer DB config: localBranch={}, peers={}", localBranchId, map.keySet());
        return Collections.unmodifiableMap(map);
    }

    private void addIfConfigured(Map<Integer, PeerInfo> map, int branchId,
                                  String url, String user, String pass) {
        if (url != null && !url.isBlank()) {
            map.put(branchId, new PeerInfo(url, user, pass));
        }
    }

    /**
     * Holds JDBC connection info for a peer node.
     */
    public record PeerInfo(String url, String username, String password) {

        /**
         * Opens a raw JDBC connection to this peer. Caller is responsible for
         * closing it. Auto-commit is OFF so the caller can manage the
         * transaction manually (required for PREPARE TRANSACTION).
         */
        public Connection openConnection() throws SQLException {
            Connection conn = DriverManager.getConnection(url, username, password);
            conn.setAutoCommit(false);
            return conn;
        }
    }
}
