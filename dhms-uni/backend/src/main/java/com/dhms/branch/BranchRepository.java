package com.dhms.branch;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

@Repository
public class BranchRepository {

    private final JdbcTemplate jdbc;

    public BranchRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private static final RowMapper<Branch> MAPPER = (ResultSet rs, int n) -> new Branch(
        rs.getInt("branch_id"),
        rs.getString("code"),
        rs.getString("city"),
        rs.getString("name"),
        toOffsetDateTime(rs, "created_at")
    );

    public List<Branch> findAll() {
        return jdbc.query(
            "SELECT branch_id, code, city, name, created_at FROM branches ORDER BY branch_id",
            MAPPER);
    }

    public Optional<Branch> findById(int branchId) {
        return jdbc.query(
            "SELECT branch_id, code, city, name, created_at FROM branches WHERE branch_id = ?",
            MAPPER, branchId).stream().findFirst();
    }

    private static OffsetDateTime toOffsetDateTime(ResultSet rs, String col) throws SQLException {
        var ts = rs.getObject(col, java.time.OffsetDateTime.class);
        return ts;
    }
}
