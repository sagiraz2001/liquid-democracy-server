package com.college.repositories;

import com.college.models.Community;
import com.college.models.Member;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

/** The community and its delegations. Members of another scope are never read here. */
@Repository
public class DelegationRepository {

    private final JdbcTemplate jdbcTemplate;

    public DelegationRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    /**
     * Makes everything that changes or freezes delegations wait in one line until the transaction ends, because a
     * cycle is made of several rows and no constraint can see it. The lock belongs to the whole database, so its
     * key contains our schema. DelegatedResultTest holds the same lock.
     */
    public void lock() {
        jdbcTemplate.query("""
                SELECT pg_advisory_xact_lock(hashtextextended(current_schema() || ':delegations:COMMUNITY', 0))""",
                rs -> { });
    }

    /** One query, so that members and delegations always belong together. */
    public Community loadCommunity() {
        Map<Long, Member> members = new LinkedHashMap<>();
        Map<Long, Long> delegations = new HashMap<>();
        jdbcTemplate.query("""
                SELECT u.id, u.full_name, u.department, u.email, u.created_at, d.delegate_id
                FROM users u LEFT JOIN delegations d ON d.delegator_id = u.id
                WHERE u.scope = 'COMMUNITY' ORDER BY u.id""",
                rs -> {
                    long id = rs.getLong("id");
                    members.put(id, new Member(id, rs.getString("full_name"), rs.getString("department"),
                            rs.getString("email"), rs.getObject("created_at", OffsetDateTime.class).toInstant()));
                    Long delegate = rs.getObject("delegate_id", Long.class);
                    if (delegate != null) {
                        delegations.put(id, delegate);
                    }
                });
        delegations.values().removeIf(delegate -> !members.containsKey(delegate)); // Somebody of another scope
        return new Community(members, delegations);
    }

    /** Chooses a delegate or replaces the earlier one. Call only under the lock, after the cycle check. */
    public void save(long delegatorId, long delegateId, Instant updatedAt) {
        jdbcTemplate.update("""
                INSERT INTO delegations (delegator_id, delegate_id, updated_at) VALUES (?, ?, ?)
                ON CONFLICT (delegator_id)
                DO UPDATE SET delegate_id = EXCLUDED.delegate_id, updated_at = EXCLUDED.updated_at""",
                delegatorId, delegateId, updatedAt.atOffset(ZoneOffset.UTC));
    }

    /** False when there was nothing to remove. */
    public boolean delete(long delegatorId) {
        return jdbcTemplate.update("DELETE FROM delegations WHERE delegator_id = ?", delegatorId) > 0;
    }
}
