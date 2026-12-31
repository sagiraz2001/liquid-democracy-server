package com.college.repositories;

import com.college.models.User;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.Optional;

/** Works only with token hashes. Expiry is written and checked with the same clock: the DB's NOW(). */
@Repository
public class TokenRepository {

    private final JdbcTemplate jdbcTemplate;

    public TokenRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public void create(String tokenHash, long userId, long maxAgeSeconds) {
        jdbcTemplate.update("""
                INSERT INTO tokens (token_hash, user_id, expires_at)
                VALUES (?, ?, NOW() + ? * INTERVAL '1 second')""",
                tokenHash, userId, maxAgeSeconds);
    }

    public Optional<User> findUserByValidToken(String tokenHash) {
        return jdbcTemplate.query("""
                SELECT u.id, u.email, u.full_name, u.department, u.dataset
                FROM tokens t JOIN users u ON u.id = t.user_id
                WHERE t.token_hash = ? AND t.revoked = FALSE AND t.expires_at > NOW()""",
                UserRepository.USER_MAPPER, tokenHash).stream().findFirst();
    }

    public void revoke(String tokenHash) {
        jdbcTemplate.update("UPDATE tokens SET revoked = TRUE WHERE token_hash = ?", tokenHash);
    }

    public void deleteExpired() {
        jdbcTemplate.update("DELETE FROM tokens WHERE expires_at <= NOW()");
    }
}
