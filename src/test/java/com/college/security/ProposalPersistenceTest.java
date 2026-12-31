package com.college.security;

import com.college.Main;
import com.college.utils.DbUtils;
import com.college.utils.Definitions;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.servlet.context.ServletWebServerApplicationContext;
import org.springframework.dao.DataIntegrityViolationException;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ProposalPersistenceTest extends ProposalTestBase {

    @Autowired
    private DbUtils dbUtils;

    /** Two complete servers, one after the other, on the same database and with the real clock. */
    @Test
    void proposalsAndSessionSurviveAServerRestart() throws Exception {
        JsonNode created;
        int testServerPort = port;
        try (var firstRun = startServer()) {
            port = firstRun.getWebServer().getPort();
            Map<String, Object> body = proposalWith("openNow", true);
            body.put("closesAt", Instant.now().plusSeconds(3600).toString());
            created = published(body);
        }
        try (var secondRun = startServer()) {
            port = secondRun.getWebServer().getPort();
            assertThat(bodyOf(get("/proposals/" + created.get("id")), 200).get("proposal")).isEqualTo(created);
            assertThat(ownProposals()).isEqualTo(1);
        } finally {
            port = testServerPort;
        }
    }

    @Test
    void creatingTheTablesAgainKeepsTheData() throws Exception {
        long id = published(proposal()).get("id").asLong();
        Map<String, Object> before = jdbc.queryForMap("SELECT * FROM proposals WHERE id = ?", id);
        // Everything outside the team schema, which may hold tables of other projects
        String otherTables = "SELECT schemaname || '.' || tablename FROM pg_tables WHERE schemaname <> ? ORDER BY 1";
        List<String> tablesBefore = jdbc.queryForList(otherTables, String.class, Definitions.TEAM_NAME);
        dbUtils.run(null);
        dbUtils.run(null);
        assertThat(jdbc.queryForMap("SELECT * FROM proposals WHERE id = ?", id)).isEqualTo(before);
        assertThat(jdbc.queryForList(otherTables, String.class, Definitions.TEAM_NAME)).isEqualTo(tablesBefore);
    }

    @Test
    void tableAndIndexesAreOnlyInTheTeamSchema() {
        // All schemas are searched, so a copy in public would fail the test.
        assertThat(jdbc.queryForList("SELECT schemaname FROM pg_tables WHERE tablename = 'proposals'", String.class))
                .contains(Definitions.TEAM_NAME).doesNotContain("public");
        assertThat(jdbc.queryForList("SELECT indexdef FROM pg_indexes WHERE tablename = 'proposals' AND schemaname = ?",
                String.class, Definitions.TEAM_NAME)).hasSize(3)
                .anyMatch(sql -> sql.endsWith("(scope, opens_at, closes_at)"))
                .anyMatch(sql -> sql.endsWith("(created_by)"));
        assertThat(jdbc.queryForList("""
                SELECT column_name || ' ' || data_type FROM information_schema.columns
                WHERE table_name = 'proposals' AND table_schema = ?""", String.class, Definitions.TEAM_NAME))
                .contains("opens_at timestamp with time zone", "closes_at timestamp with time zone")
                .noneMatch(column -> column.startsWith("status"));
    }

    @ParameterizedTest
    @CsvSource({"COMMUNITY,10,10", "COMMUNITY,10,9", "OTHER,10,20"})
    void theDatabaseItselfRejectsInvalidRows(String scope, long opensIn, long closesIn) {
        assertThatThrownBy(() -> insert("SAFETY", scope, NOW.plusSeconds(opensIn), NOW.plusSeconds(closesIn)))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThat(List.of(ownProposals())).containsExactly(0);
    }

    private static ServletWebServerApplicationContext startServer() {
        return (ServletWebServerApplicationContext) new SpringApplicationBuilder(Main.class).profiles("test")
                .run("--server.port=0");
    }
}
