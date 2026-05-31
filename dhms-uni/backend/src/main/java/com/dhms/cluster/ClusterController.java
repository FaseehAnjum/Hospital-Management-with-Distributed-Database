package com.dhms.cluster;

import com.dhms.config.PeerDataSourceConfig.PeerInfo;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.sql.Connection;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Cluster introspection endpoints (M0 health + M8 expansion).
 *
 *   GET /api/cluster/health    -- this node's identity (public, no auth)
 *   GET /api/cluster/nodes     -- health of all 3 nodes (pings peers)
 *   GET /api/cluster/branches  -- branch list from replicated table
 *   GET /api/cluster/explain   -- EXPLAIN VERBOSE on a global view
 *   GET /api/cluster/locks     -- pg_locks for user tables
 *   GET /api/cluster/prepared  -- pg_prepared_xacts (2PC in-flight)
 */
@RestController
@RequestMapping("/api/cluster")
public class ClusterController {

    private static final Logger log = LoggerFactory.getLogger(ClusterController.class);

    private final JdbcTemplate jdbc;
    private final Map<Integer, PeerInfo> peerInfoMap;

    @Value("${dhms.node.id:unknown}")
    private String nodeId;

    @Value("${dhms.node.branch:unknown}")
    private String branch;

    @Value("${dhms.node.branch-id:-1}")
    private int branchId;

    public ClusterController(JdbcTemplate jdbc, Map<Integer, PeerInfo> peerInfoMap) {
        this.jdbc = jdbc;
        this.peerInfoMap = peerInfoMap;
    }

    @GetMapping("/health")
    public Map<String, Object> health() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("status", "ok");
        body.put("nodeId", nodeId);
        body.put("branch", branch);
        body.put("branchId", branchId);
        body.put("timestamp", Instant.now().toString());
        return body;
    }

    /**
     * Pings every node (local + peers) and returns a per-node status.
     * Used by the Cluster page to show green/red health badges.
     */
    @GetMapping("/nodes")
    public List<Map<String, Object>> nodes() {
        List<Map<String, Object>> result = new ArrayList<>();

        // Local node
        Map<String, Object> local = new LinkedHashMap<>();
        local.put("branchId", branchId);
        local.put("nodeId", nodeId);
        local.put("branch", branch);
        local.put("status", "UP");
        local.put("local", true);
        try {
            Integer one = jdbc.queryForObject("SELECT 1", Integer.class);
            local.put("status", one != null ? "UP" : "DOWN");
        } catch (Exception e) {
            local.put("status", "DOWN");
            local.put("error", e.getMessage());
        }
        result.add(local);

        // Peer nodes
        for (Map.Entry<Integer, PeerInfo> entry : peerInfoMap.entrySet()) {
            int peerBranch = entry.getKey();
            PeerInfo peer = entry.getValue();
            Map<String, Object> info = new LinkedHashMap<>();
            info.put("branchId", peerBranch);
            info.put("nodeId", "node" + peerBranch);
            info.put("branch", branchName(peerBranch));
            info.put("local", false);

            try (Connection conn = peer.openConnection()) {
                var ps = conn.prepareStatement("SELECT 1");
                ps.executeQuery();
                conn.rollback(); // clean up the txn opened by autoCommit=false
                info.put("status", "UP");
            } catch (Exception e) {
                info.put("status", "DOWN");
                info.put("error", e.getMessage());
            }
            result.add(info);
        }

        // Sort by branchId
        result.sort((a, b) -> Integer.compare(
            (int) a.get("branchId"), (int) b.get("branchId")));
        return result;
    }

    /**
     * List of branches from the replicated reference table.
     * Also used by the RemoteTransferPanel to populate the target-branch dropdown.
     */
    @GetMapping("/branches")
    public List<Map<String, Object>> branches() {
        return jdbc.queryForList(
            "SELECT branch_id, code, city, name FROM branches ORDER BY branch_id");
    }

    /**
     * Runs EXPLAIN VERBOSE on a chosen global view and returns the plan text.
     * The professor will look for "Remote SQL" lines proving that the
     * planner pushes work to the foreign servers.
     */
    @GetMapping("/explain")
    public Map<String, Object> explain(
            @RequestParam(name = "view", defaultValue = "global_patients") String viewName) {
        // Whitelist to prevent SQL injection
        String view = switch (viewName) {
            case "global_patients"  -> "global_patients";
            case "global_bills"     -> "global_bills";
            case "global_inventory" -> "global_inventory";
            default -> "global_patients";
        };
        List<String> lines = jdbc.queryForList(
            "EXPLAIN VERBOSE SELECT * FROM " + view, String.class);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("view", view);
        body.put("plan", lines);
        return body;
    }

    /**
     * Returns pg_locks for user-level relations (filters out system catalog locks).
     */
    @GetMapping("/locks")
    public List<Map<String, Object>> locks() {
        return jdbc.queryForList(
            "SELECT l.locktype, l.relation::regclass AS relation, l.mode, "
            + "l.granted, l.pid, a.usename, a.state, a.query "
            + "FROM pg_locks l "
            + "LEFT JOIN pg_stat_activity a ON a.pid = l.pid "
            + "WHERE l.locktype = 'relation' "
            + "AND l.relation::regclass::text NOT LIKE 'pg_%' "
            + "ORDER BY l.relation::regclass, l.mode");
    }

    /**
     * Returns pg_prepared_xacts (in-flight 2PC transactions).
     * The demo pauses between PREPARE and COMMIT to show rows here.
     */
    @GetMapping("/prepared")
    public List<Map<String, Object>> prepared() {
        return jdbc.queryForList(
            "SELECT gid, prepared, owner, database FROM pg_prepared_xacts "
            + "ORDER BY prepared");
    }

    private String branchName(int bid) {
        return switch (bid) {
            case 1 -> "ISB";
            case 2 -> "LHR";
            case 3 -> "KHI";
            default -> "BRANCH-" + bid;
        };
    }
}
