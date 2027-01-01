package com.college.utils;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
public class DbUtils implements ApplicationRunner {

    private static final Logger LOGGER = LoggerFactory.getLogger(DbUtils.class);
    private final JdbcTemplate jdbcTemplate;

    public DbUtils(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    public void run(ApplicationArguments args) {
        jdbcTemplate.execute("CREATE SCHEMA IF NOT EXISTS \"" + Definitions.TEAM_NAME + "\"");
        if (!isTeamSchemaActive()) {
            throw new IllegalStateException("Cannot use the team schema. Check PostgreSQL permissions.");
        }
        createTables();
        LOGGER.info("Team schema is ready: {}", Definitions.TEAM_NAME);
    }

    // Runs on every startup: must stay idempotent and keep existing data.
    // Names are not schema-qualified because every connection already uses the team schema.
    private void createTables() {
        jdbcTemplate.execute("""
                CREATE TABLE IF NOT EXISTS users (
                    id BIGSERIAL PRIMARY KEY,
                    email VARCHAR(255) NOT NULL UNIQUE,
                    password_hash VARCHAR(255) NOT NULL,
                    full_name VARCHAR(120) NOT NULL,
                    department VARCHAR(100),
                    dataset VARCHAR(32) NOT NULL DEFAULT 'REAL'
                        CHECK (dataset IN ('REAL', 'SIMULATION', 'TEST_4')),
                    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
                )""");
        jdbcTemplate.execute("""
                CREATE TABLE IF NOT EXISTS tokens (
                    id BIGSERIAL PRIMARY KEY,
                    token_hash VARCHAR(64) NOT NULL UNIQUE,
                    user_id BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
                    expires_at TIMESTAMPTZ NOT NULL,
                    revoked BOOLEAN NOT NULL DEFAULT FALSE,
                    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
                )""");
        jdbcTemplate.execute("CREATE INDEX IF NOT EXISTS idx_users_dataset ON users(dataset)");
        jdbcTemplate.execute("CREATE INDEX IF NOT EXISTS idx_tokens_user_id ON tokens(user_id)");
        jdbcTemplate.execute("CREATE INDEX IF NOT EXISTS idx_tokens_expires_at ON tokens(expires_at)");
        // No status column: it depends on the time, so it is computed on every read.
        jdbcTemplate.execute("""
                CREATE TABLE IF NOT EXISTS proposals (
                    id BIGSERIAL PRIMARY KEY,
                    title VARCHAR(120) NOT NULL,
                    description TEXT NOT NULL,
                    topic VARCHAR(40) NOT NULL,
                    created_by BIGINT NOT NULL REFERENCES users(id),
                    opens_at TIMESTAMPTZ NOT NULL,
                    closes_at TIMESTAMPTZ NOT NULL,
                    scope VARCHAR(20) NOT NULL DEFAULT 'COMMUNITY'
                        CHECK (scope IN ('COMMUNITY', 'SIMULATION', 'DEMO_FOUR')),
                    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
                    CHECK (closes_at > opens_at)
                )""");
        jdbcTemplate.execute("""
                CREATE INDEX IF NOT EXISTS idx_proposals_scope_times ON proposals(scope, opens_at, closes_at)""");
        jdbcTemplate.execute("CREATE INDEX IF NOT EXISTS idx_proposals_created_by ON proposals(created_by)");
        addUserScope();
        // The primary key is the rule "one vote per member per proposal", also for simultaneous requests.
        jdbcTemplate.execute("""
                CREATE TABLE IF NOT EXISTS votes (
                    proposal_id BIGINT NOT NULL REFERENCES proposals(id),
                    user_id BIGINT NOT NULL REFERENCES users(id),
                    choice VARCHAR(10) NOT NULL CHECK (choice IN ('FOR', 'AGAINST')),
                    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
                    PRIMARY KEY (proposal_id, user_id)
                )""");
        jdbcTemplate.execute("CREATE INDEX IF NOT EXISTS idx_votes_proposal_choice ON votes(proposal_id, choice)");
        // The final result of a closed proposal. A row is written once and never changed.
        jdbcTemplate.execute("""
                CREATE TABLE IF NOT EXISTS proposal_snapshots (
                    proposal_id BIGINT PRIMARY KEY REFERENCES proposals(id),
                    for_direct INT NOT NULL,
                    for_total INT NOT NULL,
                    against_direct INT NOT NULL,
                    against_total INT NOT NULL,
                    not_counted INT NOT NULL,
                    eligible_voters INT NOT NULL,
                    finalized_at TIMESTAMPTZ NOT NULL
                )""");
        // The primary key is the rule "one delegate per member". Cycles are checked in DelegationService, under a lock.
        jdbcTemplate.execute("""
                CREATE TABLE IF NOT EXISTS delegations (
                    delegator_id BIGINT PRIMARY KEY REFERENCES users(id),
                    delegate_id BIGINT NOT NULL REFERENCES users(id),
                    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
                    CHECK (delegator_id <> delegate_id)
                )""");
        jdbcTemplate.execute("CREATE INDEX IF NOT EXISTS idx_delegations_delegate_id ON delegations(delegate_id)");
        // How each eligible member's vote counted in a closed proposal, and the path it took. Written once, together
        // with the proposal's row in proposal_snapshots. Proposals that stage 3 closed have no rows here.
        jdbcTemplate.execute("""
                CREATE TABLE IF NOT EXISTS proposal_vote_resolutions (
                    proposal_id BIGINT NOT NULL REFERENCES proposals(id),
                    user_id BIGINT NOT NULL REFERENCES users(id),
                    status VARCHAR(20) NOT NULL
                        CHECK (status IN ('VOTED_DIRECT', 'VOTED_DELEGATED', 'NOT_COUNTED')),
                    choice VARCHAR(10) CHECK (choice IS NULL OR choice IN ('FOR', 'AGAINST')),
                    overrode_delegation BOOLEAN NOT NULL DEFAULT FALSE,
                    path_json TEXT NOT NULL,
                    finalized_at TIMESTAMPTZ NOT NULL,
                    PRIMARY KEY (proposal_id, user_id)
                )""");
    }

    /** Stage 1 created users without a scope. The default makes every existing member a community member. */
    private void addUserScope() {
        jdbcTemplate.execute("""
                ALTER TABLE users ADD COLUMN IF NOT EXISTS scope VARCHAR(20) NOT NULL DEFAULT 'COMMUNITY'""");
        // PostgreSQL has no ADD CONSTRAINT IF NOT EXISTS.
        jdbcTemplate.execute("""
                DO $$ BEGIN
                    IF NOT EXISTS (SELECT 1 FROM pg_constraint
                                   WHERE conrelid = 'users'::regclass AND conname = 'users_scope_check') THEN
                        ALTER TABLE users ADD CONSTRAINT users_scope_check
                            CHECK (scope IN ('COMMUNITY', 'SIMULATION', 'DEMO_FOUR'));
                    END IF;
                END $$""");
        // The older dataset column names the same groups, so a simulated user is never counted as a real one.
        jdbcTemplate.execute("""
                UPDATE users SET scope = CASE dataset WHEN 'SIMULATION' THEN 'SIMULATION' ELSE 'DEMO_FOUR' END
                WHERE dataset <> 'REAL' AND scope = 'COMMUNITY'""");
    }

    public boolean isTeamSchemaActive() {
        String schema = jdbcTemplate.queryForObject("SELECT current_schema()", String.class);
        return Definitions.TEAM_NAME.equals(schema);
    }
}
