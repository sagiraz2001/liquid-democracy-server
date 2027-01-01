package com.college.repositories;

import com.college.models.Proposal;
import com.college.models.ProposalCounts;
import com.college.models.ProposalStatus;
import com.college.models.ProposalTopic;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

/**
 * Community proposals only: every query is limited to scope COMMUNITY, so simulation and demo data cannot leak.
 * There is no update or delete, because a published proposal never changes.
 * The SQL is joined only from the constants below; every value is a parameter.
 */
@Repository
public class ProposalRepository {

    private static final String COLUMNS = """
            SELECT p.id, p.title, p.description, p.topic, p.created_by, p.opens_at, p.closes_at, p.created_at,
                   u.full_name, u.department
            """;
    private static final String FROM_COMMUNITY = """
            FROM proposals p JOIN users u ON u.id = p.created_by
            WHERE p.scope = 'COMMUNITY'
            """;
    /** The same rule as ProposalStatus.at(). ProposalApiTest checks that they agree at every boundary. */
    private static final String STATUS = """
            CASE WHEN :now < p.opens_at THEN 'SCHEDULED' WHEN :now < p.closes_at THEN 'OPEN' ELSE 'CLOSED' END
            """;

    private static final RowMapper<Proposal> PROPOSAL_MAPPER = (rs, rowNum) -> new Proposal(
            rs.getLong("id"),
            rs.getString("title"),
            rs.getString("description"),
            ProposalTopic.valueOf(rs.getString("topic")),
            rs.getLong("created_by"),
            rs.getString("full_name"),
            rs.getString("department"),
            instant(rs, "opens_at"),
            instant(rs, "closes_at"),
            instant(rs, "created_at"));

    private final NamedParameterJdbcTemplate jdbcTemplate;

    public ProposalRepository(NamedParameterJdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public Proposal create(String title, String description, ProposalTopic topic, long createdBy,
                           Instant opensAt, Instant closesAt, Instant createdAt) {
        return jdbcTemplate.queryForObject("""
                WITH p AS (
                    INSERT INTO proposals (title, description, topic, created_by, opens_at, closes_at, scope, created_at)
                    VALUES (:title, :description, :topic, :createdBy, :opensAt, :closesAt, 'COMMUNITY', :createdAt)
                    RETURNING *
                )
                """ + COLUMNS + "FROM p JOIN users u ON u.id = p.created_by",
                new MapSqlParameterSource()
                        .addValue("title", title)
                        .addValue("description", description)
                        .addValue("topic", topic.name())
                        .addValue("createdBy", createdBy)
                        .addValue("opensAt", utc(opensAt))
                        .addValue("closesAt", utc(closesAt))
                        .addValue("createdAt", utc(createdAt)),
                PROPOSAL_MAPPER);
    }

    public Optional<Proposal> findById(long id) {
        return jdbcTemplate.query(COLUMNS + FROM_COMMUNITY + "AND p.id = :id",
                new MapSqlParameterSource("id", id), PROPOSAL_MAPPER).stream().findFirst();
    }

    /** Many members can hold this lock together. It only makes freezing the result wait until the votes are stored. */
    public Optional<Proposal> lockForVoting(long id) {
        return jdbcTemplate.query(COLUMNS + FROM_COMMUNITY + "AND p.id = :id FOR SHARE OF p",
                new MapSqlParameterSource("id", id), PROPOSAL_MAPPER).stream().findFirst();
    }

    /** Waits for every lockForVoting. Always in the order of the IDs, so two requests cannot block each other. */
    public void lockForFreezing(Collection<Long> ids) {
        jdbcTemplate.queryForList("SELECT id FROM proposals WHERE id = ANY(:ids) ORDER BY id FOR UPDATE",
                new MapSqlParameterSource("ids", ids.toArray(Long[]::new)), Long.class);
    }

    /** Closed proposals whose result nobody has needed yet, so it is not frozen. Usually there are none. */
    public List<Proposal> findClosedWithoutResult(Instant now) {
        return jdbcTemplate.query(COLUMNS + FROM_COMMUNITY + """
                AND p.closes_at <= :now
                AND NOT EXISTS (SELECT 1 FROM proposal_snapshots s WHERE s.proposal_id = p.id)""",
                new MapSqlParameterSource("now", utc(now)), PROPOSAL_MAPPER);
    }

    /**
     * A null filter means "all". Open proposals come first (closing soonest first), then scheduled
     * (opening soonest first), then closed (closed most recently first).
     */
    public List<Proposal> findAll(ProposalStatus status, ProposalTopic topic, Instant now) {
        return jdbcTemplate.query(COLUMNS + FROM_COMMUNITY + """
                AND (CAST(:topic AS VARCHAR) IS NULL OR p.topic = :topic)
                AND (CAST(:status AS VARCHAR) IS NULL OR %1$s = :status)
                ORDER BY CASE %1$s WHEN 'OPEN' THEN 1 WHEN 'SCHEDULED' THEN 2 ELSE 3 END,
                         CASE %1$s WHEN 'OPEN' THEN p.closes_at WHEN 'SCHEDULED' THEN p.opens_at END,
                         p.closes_at DESC, p.id DESC
                """.formatted(STATUS),
                new MapSqlParameterSource("now", utc(now))
                        .addValue("topic", topic == null ? null : topic.name())
                        .addValue("status", status == null ? null : status.name()),
                PROPOSAL_MAPPER);
    }

    public ProposalCounts count(Instant now) {
        return jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FILTER (WHERE %1$s = 'OPEN') AS open_count,
                       COUNT(*) FILTER (WHERE %1$s = 'SCHEDULED') AS scheduled_count,
                       COUNT(*) FILTER (WHERE %1$s = 'CLOSED') AS closed_count,
                       COUNT(*) AS total_count
                """.formatted(STATUS) + FROM_COMMUNITY,
                new MapSqlParameterSource("now", utc(now)),
                (rs, rowNum) -> new ProposalCounts(rs.getLong("open_count"), rs.getLong("scheduled_count"),
                        rs.getLong("closed_count"), rs.getLong("total_count")));
    }

    /** The PostgreSQL driver accepts OffsetDateTime but not Instant. */
    private static OffsetDateTime utc(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        return rs.getObject(column, OffsetDateTime.class).toInstant();
    }
}
