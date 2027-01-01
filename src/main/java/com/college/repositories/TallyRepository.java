package com.college.repositories;

import com.college.engine.LiquidResult;
import com.college.models.MyVote;
import com.college.models.Tally;
import com.college.models.VoteChoice;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Reads the votes that LiquidTallyEngine counts, and stores frozen results. Every method takes many proposals, so
 * a list needs one query.
 */
@Repository
public class TallyRepository {

    /** Paths are stored in parts of about this many characters, so that very long chains cannot fill the memory. */
    private static final int MAX_CHARACTERS_AT_ONCE = 4_000_000;
    private static final TypeReference<List<MyVote.Step>> PATH = new TypeReference<>() { };

    private final NamedParameterJdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;

    public TallyRepository(NamedParameterJdbcTemplate jdbcTemplate, ObjectMapper objectMapper) {
        this.jdbcTemplate = jdbcTemplate;
        this.objectMapper = objectMapper;
    }

    /** All personal votes, by proposal and user. Only for counting: never return this map to a client. */
    public Map<Long, Map<Long, VoteChoice>> findVotes(Collection<Long> proposalIds) {
        Map<Long, Map<Long, VoteChoice>> votes = new HashMap<>();
        jdbcTemplate.query("SELECT proposal_id, user_id, choice FROM votes WHERE proposal_id = ANY(:ids)",
                ids(proposalIds),
                rs -> {
                    votes.computeIfAbsent(rs.getLong("proposal_id"), id -> new HashMap<>())
                            .put(rs.getLong("user_id"), VoteChoice.valueOf(rs.getString("choice")));
                });
        return votes;
    }

    /** Proposals that are not frozen yet are missing from the map. */
    public Map<Long, Tally> findFinal(Collection<Long> proposalIds) {
        Map<Long, Tally> tallies = new HashMap<>();
        jdbcTemplate.query("""
                SELECT proposal_id, for_direct, for_total, against_direct, against_total, not_counted, eligible_voters
                FROM proposal_snapshots WHERE proposal_id = ANY(:ids)""",
                ids(proposalIds),
                rs -> {
                    tallies.put(rs.getLong("proposal_id"), new Tally(rs.getInt("for_direct"), rs.getInt("for_total"),
                            rs.getInt("against_direct"), rs.getInt("against_total"), rs.getInt("not_counted"),
                            rs.getInt("eligible_voters"), true));
                });
        return tallies;
    }

    /** The frozen votes of these users in closed proposals, by proposal and user. */
    public Map<Long, Map<Long, MyVote>> findFinalVotes(Collection<Long> proposalIds, Collection<Long> userIds) {
        Map<Long, Map<Long, MyVote>> votes = new HashMap<>();
        jdbcTemplate.query("""
                SELECT p.id AS proposal_id, u.id AS user_id, u.scope = 'COMMUNITY' AS is_in_community,
                       u.created_at < p.closes_at AS is_in_time, v.choice AS personal_choice,
                       r.status, r.choice, r.overrode_delegation, r.path_json
                FROM proposals p CROSS JOIN users u
                LEFT JOIN proposal_vote_resolutions r ON r.proposal_id = p.id AND r.user_id = u.id
                LEFT JOIN votes v ON v.proposal_id = p.id AND v.user_id = u.id
                WHERE p.id = ANY(:ids) AND u.id = ANY(:userIds)""",
                ids(proposalIds).addValue("userIds", userIds.toArray(Long[]::new)),
                rs -> {
                    votes.computeIfAbsent(rs.getLong("proposal_id"), id -> new HashMap<>())
                            .put(rs.getLong("user_id"), finalVote(rs));
                });
        return votes;
    }

    private MyVote finalVote(ResultSet rs) throws SQLException {
        if (rs.getString("status") != null) {
            return MyVote.of(MyVote.Status.valueOf(rs.getString("status")), choice(rs.getString("choice")),
                    rs.getBoolean("overrode_delegation"), parsePath(rs.getString("path_json")));
        }
        if (!rs.getBoolean("is_in_community")) {
            return MyVote.ofOutsider();
        }
        if (!rs.getBoolean("is_in_time")) {
            return MyVote.registeredAfterClose();
        }
        // Frozen by stage 3, which stored only the totals. There were no delegations, so the personal vote is everything.
        VoteChoice choice = choice(rs.getString("personal_choice"));
        return MyVote.of(choice == null ? MyVote.Status.NOT_COUNTED : MyVote.Status.VOTED_DIRECT, choice, false, List.of());
    }

    /** The first result stored for a proposal stays forever; a later attempt changes nothing. */
    public void saveFinal(Map<Long, LiquidResult> results, Instant finalizedAt) {
        jdbcTemplate.batchUpdate("""
                INSERT INTO proposal_snapshots (proposal_id, for_direct, for_total, against_direct, against_total,
                                                not_counted, eligible_voters, finalized_at)
                VALUES (:proposalId, :forDirect, :forTotal, :againstDirect, :againstTotal,
                        :notCounted, :eligibleVoters, :finalizedAt)
                ON CONFLICT (proposal_id) DO NOTHING""",
                results.entrySet().stream().map(entry -> snapshot(entry.getKey(), entry.getValue().tally(), finalizedAt))
                        .toArray(MapSqlParameterSource[]::new));
        List<FinalVote> waiting = new ArrayList<>();
        int characters = 0;
        for (Map.Entry<Long, LiquidResult> result : results.entrySet()) {
            for (Long userId : result.getValue().eligibleUserIds()) {
                MyVote vote = result.getValue().voteOf(userId);
                FinalVote finalVote = new FinalVote(result.getKey(), userId, vote, writePath(vote.path()));
                waiting.add(finalVote);
                characters += finalVote.pathJson().length();
                if (characters > MAX_CHARACTERS_AT_ONCE) {
                    saveFinalVotes(waiting, finalizedAt);
                    waiting.clear();
                    characters = 0;
                }
            }
        }
        if (!waiting.isEmpty()) {
            saveFinalVotes(waiting, finalizedAt);
        }
    }

    /** One statement with one array for each column, because a statement for each member would be slow. */
    private void saveFinalVotes(List<FinalVote> votes, Instant finalizedAt) {
        jdbcTemplate.update("""
                INSERT INTO proposal_vote_resolutions
                    (proposal_id, user_id, status, choice, overrode_delegation, path_json, finalized_at)
                SELECT proposal_id, user_id, status, choice, overrode_delegation, path_json, :finalizedAt
                FROM unnest(:proposalIds, :userIds, :statuses, :choices, :overrides, :paths)
                    AS final_vote (proposal_id, user_id, status, choice, overrode_delegation, path_json)
                ON CONFLICT (proposal_id, user_id) DO NOTHING""",
                new MapSqlParameterSource("finalizedAt", finalizedAt.atOffset(ZoneOffset.UTC))
                        .addValue("proposalIds", votes.stream().map(FinalVote::proposalId).toArray(Long[]::new))
                        .addValue("userIds", votes.stream().map(FinalVote::userId).toArray(Long[]::new))
                        .addValue("statuses", votes.stream().map(vote -> vote.vote().status().name()).toArray(String[]::new))
                        .addValue("choices", votes.stream().map(vote -> vote.vote().choice())
                                .map(choice -> choice == null ? null : choice.name()).toArray(String[]::new))
                        .addValue("overrides", votes.stream().map(vote -> vote.vote().overrodeDelegation()).toArray(Boolean[]::new))
                        .addValue("paths", votes.stream().map(FinalVote::pathJson).toArray(String[]::new)));
    }

    private static MapSqlParameterSource snapshot(long proposalId, Tally tally, Instant finalizedAt) {
        return new MapSqlParameterSource("proposalId", proposalId)
                .addValue("forDirect", tally.forDirect())
                .addValue("forTotal", tally.forTotal())
                .addValue("againstDirect", tally.againstDirect())
                .addValue("againstTotal", tally.againstTotal())
                .addValue("notCounted", tally.notCounted())
                .addValue("eligibleVoters", tally.eligibleVoters())
                .addValue("finalizedAt", finalizedAt.atOffset(ZoneOffset.UTC));
    }

    private String writePath(List<MyVote.Step> path) {
        try {
            return objectMapper.writeValueAsString(path);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Cannot write a vote path", e);
        }
    }

    private List<MyVote.Step> parsePath(String json) {
        try {
            return objectMapper.readValue(json, PATH);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Cannot read a stored vote path", e);
        }
    }

    private static VoteChoice choice(String value) {
        return value == null ? null : VoteChoice.valueOf(value);
    }

    private static MapSqlParameterSource ids(Collection<Long> proposalIds) {
        return new MapSqlParameterSource("ids", proposalIds.toArray(Long[]::new));
    }

    private record FinalVote(Long proposalId, Long userId, MyVote vote, String pathJson) {
    }
}
