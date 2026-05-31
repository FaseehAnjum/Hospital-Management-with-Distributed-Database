package com.dhms.patient;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

/**
 * All SQL is hand-written for clarity:
 *   - findAllLocal / findLocalById -- read THIS node's `patients` only.
 *   - findGlobalByCnic             -- reads the global_patients VIEW so the
 *                                     query fans out across all 3 nodes via
 *                                     postgres_fdw. This is the M3 proof of
 *                                     distributed query processing inside
 *                                     the application path.
 *   - createLocal                  -- inserts on this node, with branch_id
 *                                     pinned to the node's own branch_id.
 */
@Repository
public class PatientRepository {

    private final JdbcTemplate jdbc;

    public PatientRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private static final String LOCAL_COLS =
        "id, branch_id, cnic, full_name, dob, gender, contact, created_at";

    private static final String GLOBAL_COLS = LOCAL_COLS;

    private static final RowMapper<Patient> MAPPER = (ResultSet rs, int n) -> new Patient(
        rs.getLong("id"),
        rs.getInt("branch_id"),
        rs.getString("cnic"),
        rs.getString("full_name"),
        rs.getObject("dob", LocalDate.class),
        rs.getString("gender"),
        rs.getString("contact"),
        rs.getObject("created_at", java.time.OffsetDateTime.class)
    );

    public List<Patient> findAllLocal() {
        return jdbc.query(
            "SELECT " + LOCAL_COLS + " FROM patients ORDER BY id",
            MAPPER);
    }

    public Optional<Patient> findLocalById(long id) {
        return jdbc.query(
            "SELECT " + LOCAL_COLS + " FROM patients WHERE id = ?",
            MAPPER, id).stream().findFirst();
    }

    /**
     * M8: reads ALL patients from the global_patients view (FDW-backed union).
     * This will throw if any peer is down. The controller catches the
     * exception and falls back to findAllLocal().
     */
    public List<Patient> findAllGlobal() {
        return jdbc.query(
            "SELECT " + GLOBAL_COLS + " FROM global_patients ORDER BY branch_id, id",
            MAPPER);
    }

    /**
     * THE distributed query. Reads global_patients, which UNIONs the local
     * `patients` table with the foreign tables remote_node*.patients, so a
     * single REST call returns rows that physically live on all three nodes.
     */
    public List<Patient> findGlobalByCnic(String cnic) {
        return jdbc.query(
            "SELECT " + GLOBAL_COLS + " FROM global_patients WHERE cnic = ? ORDER BY branch_id, id",
            MAPPER, cnic);
    }

    public Patient createLocal(int branchId, PatientCreateRequest req) {
        Long newId = jdbc.queryForObject(
            "INSERT INTO patients (branch_id, cnic, full_name, dob, gender, contact) " +
            "VALUES (?, ?, ?, ?, ?, ?) RETURNING id",
            new Object[] {
                branchId,
                req.cnic(),
                req.fullName(),
                req.dob(),
                req.gender(),
                req.contact()
            },
            new int[] {
                Types.INTEGER, Types.VARCHAR, Types.VARCHAR,
                Types.DATE,    Types.CHAR,    Types.VARCHAR
            },
            Long.class);

        return findLocalById(newId).orElseThrow(() ->
            new IllegalStateException("inserted patient id=" + newId + " not found on read-back"));
    }
}
