package com.college.repositories;

import com.college.models.User;
import com.college.models.UserCredentials;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public class UserRepository {

    static final RowMapper<User> USER_MAPPER = (rs, rowNum) -> new User(
            rs.getLong("id"),
            rs.getString("email"),
            rs.getString("full_name"),
            rs.getString("department"),
            rs.getString("dataset"));

    private final JdbcTemplate jdbcTemplate;

    public UserRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    /** Throws DuplicateKeyException if the email is taken, including under simultaneous requests. */
    public User create(String email, String passwordHash, String fullName, String department, String dataset) {
        return jdbcTemplate.queryForObject("""
                INSERT INTO users (email, password_hash, full_name, department, dataset)
                VALUES (?, ?, ?, ?, ?)
                RETURNING id, email, full_name, department, dataset""",
                USER_MAPPER, email, passwordHash, fullName, department, dataset);
    }

    public Optional<UserCredentials> findCredentialsByEmail(String email) {
        return jdbcTemplate.query("""
                SELECT id, email, full_name, department, dataset, password_hash
                FROM users WHERE email = ?""",
                (rs, rowNum) -> new UserCredentials(USER_MAPPER.mapRow(rs, rowNum), rs.getString("password_hash")),
                email).stream().findFirst();
    }

    public Optional<User> findById(long id) {
        return jdbcTemplate.query("SELECT id, email, full_name, department, dataset FROM users WHERE id = ?",
                USER_MAPPER, id).stream().findFirst();
    }
}
