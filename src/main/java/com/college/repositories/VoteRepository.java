package com.college.repositories;

import com.college.models.VoteChoice;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;

/** Personal votes. A vote is always read for one named user; results are counted in TallyRepository. */
@Repository
public class VoteRepository {

    private final NamedParameterJdbcTemplate jdbcTemplate;

    public VoteRepository(NamedParameterJdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    /** One statement for a first vote, a changed vote and a repeated one, so simultaneous requests cannot clash. */
    public void save(long proposalId, long userId, VoteChoice choice, Instant updatedAt) {
        jdbcTemplate.update("""
                INSERT INTO votes (proposal_id, user_id, choice, updated_at)
                VALUES (:proposalId, :userId, :choice, :updatedAt)
                ON CONFLICT (proposal_id, user_id)
                DO UPDATE SET choice = EXCLUDED.choice, updated_at = EXCLUDED.updated_at""",
                new MapSqlParameterSource("proposalId", proposalId)
                        .addValue("userId", userId)
                        .addValue("choice", choice.name())
                        .addValue("updatedAt", updatedAt.atOffset(ZoneOffset.UTC)));
    }

    public void delete(long proposalId, long userId) {
        jdbcTemplate.update("DELETE FROM votes WHERE proposal_id = :proposalId AND user_id = :userId",
                new MapSqlParameterSource("proposalId", proposalId).addValue("userId", userId));
    }

    /** The user's own choices by proposal ID. Proposals without a vote of this user are missing from the map. */
    public Map<Long, VoteChoice> findChoices(long userId, Collection<Long> proposalIds) {
        Map<Long, VoteChoice> choices = new HashMap<>();
        jdbcTemplate.query("""
                SELECT proposal_id, choice FROM votes
                WHERE user_id = :userId AND proposal_id = ANY(:proposalIds)""",
                new MapSqlParameterSource("userId", userId).addValue("proposalIds", proposalIds.toArray(Long[]::new)),
                rs -> {
                    choices.put(rs.getLong("proposal_id"), VoteChoice.valueOf(rs.getString("choice")));
                });
        return choices;
    }
}
