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
    }

    public boolean isTeamSchemaActive() {
        String schema = jdbcTemplate.queryForObject("SELECT current_schema()", String.class);
        return Definitions.TEAM_NAME.equals(schema);
    }
}
