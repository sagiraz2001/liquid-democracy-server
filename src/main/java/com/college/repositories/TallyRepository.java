package com.college.repositories;

import com.college.models.Tally;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;

/** Counts live results and stores frozen ones. Every method takes many proposals, so a list needs one query. */
@Repository
public class TallyRepository {

    private final NamedParameterJdbcTemplate jdbcTemplate;

    public TallyRepository(NamedParameterJdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    /**
     * The only place where votes are counted. An eligible voter is a community member who registered before the
     * closing time: while a proposal is open that is everyone, and afterwards the number no longer grows,
     * even if the result is frozen later.
     */
    public Map<Long, Tally> count(Collection<Long> proposalIds) {
        Map<Long, Tally> tallies = new HashMap<>();
        jdbcTemplate.query("""
                SELECT p.id,
                       COUNT(*) FILTER (WHERE vote.choice = 'FOR') AS votes_for,
                       COUNT(*) FILTER (WHERE vote.choice = 'AGAINST') AS votes_against,
                       (SELECT COUNT(*) FROM users u
                        WHERE u.scope = 'COMMUNITY' AND u.created_at < p.closes_at) AS eligible_voters
                FROM proposals p
                LEFT JOIN (SELECT v.proposal_id, v.choice
                           FROM votes v JOIN users voter ON voter.id = v.user_id AND voter.scope = 'COMMUNITY'
                          ) vote ON vote.proposal_id = p.id
                WHERE p.id = ANY(:ids)
                GROUP BY p.id""",
                ids(proposalIds),
                rs -> {
                    tallies.put(rs.getLong("id"), Tally.ofDirectVotes(rs.getInt("votes_for"),
                            rs.getInt("votes_against"), rs.getInt("eligible_voters")));
                });
        return tallies;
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

    /** The first result stored for a proposal stays forever; a later attempt changes nothing. */
    public void saveFinal(Map<Long, Tally> tallies, Instant finalizedAt) {
        jdbcTemplate.batchUpdate("""
                INSERT INTO proposal_snapshots (proposal_id, for_direct, for_total, against_direct, against_total,
                                                not_counted, eligible_voters, finalized_at)
                VALUES (:proposalId, :forDirect, :forTotal, :againstDirect, :againstTotal,
                        :notCounted, :eligibleVoters, :finalizedAt)
                ON CONFLICT (proposal_id) DO NOTHING""",
                tallies.entrySet().stream().map(entry -> new MapSqlParameterSource()
                        .addValue("proposalId", entry.getKey())
                        .addValue("forDirect", entry.getValue().forDirect())
                        .addValue("forTotal", entry.getValue().forTotal())
                        .addValue("againstDirect", entry.getValue().againstDirect())
                        .addValue("againstTotal", entry.getValue().againstTotal())
                        .addValue("notCounted", entry.getValue().notCounted())
                        .addValue("eligibleVoters", entry.getValue().eligibleVoters())
                        .addValue("finalizedAt", finalizedAt.atOffset(ZoneOffset.UTC)))
                        .toArray(MapSqlParameterSource[]::new));
    }

    private static MapSqlParameterSource ids(Collection<Long> proposalIds) {
        return new MapSqlParameterSource("ids", proposalIds.toArray(Long[]::new));
    }
}
