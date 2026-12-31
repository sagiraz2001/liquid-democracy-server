package com.college.security;

import com.college.Main;
import com.college.utils.DbUtils;
import com.college.utils.Definitions;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.servlet.context.ServletWebServerApplicationContext;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

import java.net.http.HttpResponse;
import java.sql.Connection;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Frozen results, simultaneous requests, and the database rules behind them. */
class VoteResultTest extends VoteTestBase {

    @Autowired
    private DbUtils dbUtils;

    /** If readFirst is false, nobody looks at the proposal until after the new member has registered. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void aMemberWhoRegistersAfterTheCloseChangesNothing(boolean readFirst) throws Exception {
        long id = openProposal();
        String other = registeredCookie(newEmail());
        bodyOf(vote(id, FOR), 200);
        bodyOf(vote(other, "/proposals/" + id + "/vote", AGAINST), 200);
        int eligible = eligible();
        setClock(CLOSES);
        if (readFirst) {
            assertTally(proposalWithId(id).get("tally"), 1, 1, eligible, true);
        }
        registeredCookie(newEmail()); // Exactly at the closing moment
        setClock(CLOSES.plusSeconds(60));
        String late = registeredCookie(newEmail());

        assertTally(proposalWithId(id).get("tally"), 1, 1, eligible, true);
        Map<String, Object> snapshot = jdbc.queryForMap("SELECT * FROM proposal_snapshots WHERE proposal_id = ?", id);
        assertThat(snapshot).containsEntry("for_direct", 1).containsEntry("for_total", 1)
                .containsEntry("against_direct", 1).containsEntry("against_total", 1)
                .containsEntry("not_counted", eligible - 2).containsEntry("eligible_voters", eligible);

        cookie = late;
        setClock(CLOSES.plusSeconds(86_400));
        assertTally(proposalWithId(id).get("tally"), 1, 1, eligible, true);
        assertThat(jdbc.queryForMap("SELECT * FROM proposal_snapshots WHERE proposal_id = ?", id)).isEqualTo(snapshot);
    }

    @Test
    void aNewMemberIsEligibleForAnOpenProposalAtOnce() throws Exception {
        long id = openProposal();
        int before = proposalWithId(id).get("tally").get("eligibleVoters").asInt();
        registeredCookie(newEmail());
        assertTally(proposalWithId(id).get("tally"), 0, 0, before + 1, false);
    }

    /** Even a direct change in the votes table does not reach a frozen result. */
    @Test
    void aFrozenResultIsReadAndNeverCountedAgain() throws Exception {
        long id = openProposal();
        bodyOf(vote(id, FOR), 200);
        setClock(CLOSES);
        JsonNode frozen = proposalWithId(id).get("tally");
        jdbc.update("UPDATE votes SET choice = 'AGAINST' WHERE proposal_id = ?", id);
        assertThat(proposalWithId(id).get("tally")).isEqualTo(frozen);
    }

    /** Two complete servers, one after the other, on the same database and with the real clock. */
    @Test
    void votesAndFrozenResultsSurviveAServerRestart() throws Exception {
        long open;
        long closed;
        JsonNode openBefore;
        JsonNode closedBefore;
        int testServerPort = port;
        try (var firstRun = startServer()) {
            port = firstRun.getWebServer().getPort();
            open = published(openUntil(Instant.now().plusSeconds(3600))).get("id").asLong();
            closed = published(openUntil(Instant.now().plusSeconds(3600))).get("id").asLong();
            bodyOf(vote(open, FOR), 200);
            bodyOf(vote(closed, AGAINST), 200);
            // The API needs at least a minute between opening and closing.
            jdbc.update("UPDATE proposals SET opens_at = NOW() - INTERVAL '1 hour', closes_at = NOW() WHERE id = ?", closed);
            jdbc.update("UPDATE users SET created_at = NOW() - INTERVAL '1 day' WHERE email = ?", email);
            openBefore = proposalWithId(open);
            closedBefore = proposalWithId(closed);
            assertThat(openBefore.get("tally").get("forTotal").asInt()).isEqualTo(1);
            assertThat(closedBefore.get("tally").get("againstTotal").asInt()).isEqualTo(1);
            assertThat(closedBefore.get("tally").get("isFinal").asBoolean()).isTrue();
        }
        List<Map<String, Object>> rows = rows(open, closed);
        try (var secondRun = startServer()) {
            port = secondRun.getWebServer().getPort();
            assertThat(proposalWithId(open)).isEqualTo(openBefore);
            assertThat(proposalWithId(closed)).isEqualTo(closedBefore);
            assertThat(rows(open, closed)).isEqualTo(rows);
        } finally {
            port = testServerPort;
        }
    }

    @Test
    void creatingTheTablesAgainKeepsTheDataAndAddsNothingElsewhere() throws Exception {
        long id = openProposal();
        bodyOf(vote(id, FOR), 200);
        long closed = insert("SAFETY", "COMMUNITY", NOW.minusSeconds(60), NOW);
        proposalWithId(closed);
        List<Map<String, Object>> rows = rows(id, closed);
        String checks = "SELECT COUNT(*) FROM pg_constraint WHERE conrelid = 'users'::regclass AND contype = 'c'";
        int checksBefore = jdbc.queryForObject(checks, Integer.class);
        dbUtils.run(null);
        dbUtils.run(null);
        assertThat(rows(id, closed)).isEqualTo(rows);
        assertThat(jdbc.queryForObject(checks, Integer.class)).isEqualTo(checksBefore);
        for (String table : List.of("votes", "proposal_snapshots")) {
            assertThat(jdbc.queryForList("SELECT schemaname FROM pg_tables WHERE tablename = ?", String.class, table))
                    .contains(Definitions.TEAM_NAME).doesNotContain("public");
        }
    }

    /**
     * A database of stage 2: users without the new column, one of them simulated. PostgreSQL can undo a table
     * change, so everything happens in one transaction that is rolled back.
     */
    @Test
    void anExistingUsersTableGetsTheScopeColumn() throws Exception {
        String simulated = newEmail();
        registeredCookie(simulated);
        try (Connection connection = jdbc.getDataSource().getConnection()) {
            connection.setAutoCommit(false);
            try {
                JdbcTemplate old = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
                old.update("UPDATE users SET dataset = 'SIMULATION' WHERE email = ?", simulated);
                old.execute("ALTER TABLE users DROP COLUMN scope"); // Also drops its check
                new DbUtils(old).run(null);
                String scope = "SELECT scope FROM users WHERE email = ?";
                assertThat(old.queryForObject(scope, String.class, email)).isEqualTo("COMMUNITY");
                assertThat(old.queryForObject(scope, String.class, simulated)).isEqualTo("SIMULATION");
                assertThatThrownBy(() -> old.update("UPDATE users SET scope = 'OTHER' WHERE email = ?", email))
                        .isInstanceOf(DataIntegrityViolationException.class);
            } finally {
                connection.rollback();
                connection.setAutoCommit(true);
            }
        }
    }

    @Test
    void theDatabaseItselfRejectsInvalidVotes() throws Exception {
        long id = openProposal();
        bodyOf(vote(id, FOR), 200);
        String insert = "INSERT INTO votes (proposal_id, user_id, choice) SELECT ?, id, ? FROM users WHERE email = ?";
        assertThatThrownBy(() -> jdbc.update(insert, id, "AGAINST", email)) // A second vote
                .isInstanceOf(DataIntegrityViolationException.class);
        long another = openProposal();
        assertThatThrownBy(() -> jdbc.update(insert, another, "MAYBE", email))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update(insert, 999_999_999_999L, "FOR", email))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThat(jdbc.queryForList("SELECT indexdef FROM pg_indexes WHERE tablename = 'votes' AND schemaname = ?",
                String.class, Definitions.TEAM_NAME)).anyMatch(sql -> sql.endsWith("(proposal_id, choice)"));
    }

    @Test
    void simultaneousVotesOfOneMemberLeaveOneVote() throws Exception {
        long id = openProposal();
        int eligible = eligible();
        for (int round = 0; round < 5; round++) {
            List<CompletableFuture<HttpResponse<String>>> requests = new ArrayList<>();
            for (int i = 0; i < 10; i++) {
                requests.add(http.sendAsync(voteRequest(cookie, "/proposals/" + id + "/vote", i % 2 == 0 ? FOR : AGAINST)
                        .build(), HttpResponse.BodyHandlers.ofString()));
            }
            for (var request : requests) {
                JsonNode tally = bodyOf(request.join(), 200).get("tally");
                assertInvariant(tally);
                assertThat(tally.get("forTotal").asInt() + tally.get("againstTotal").asInt()).isEqualTo(1);
            }
            assertThat(storedVotes(id)).isEqualTo(1);
            JsonNode proposal = proposalWithId(id);
            boolean isFor = proposal.get("myVote").get("choice").asText().equals("FOR");
            assertTally(proposal.get("tally"), isFor ? 1 : 0, isFor ? 0 : 1, eligible, false);
        }
    }

    @Test
    void simultaneousVotesOfManyMembersAreAllCounted() throws Exception {
        long id = openProposal();
        List<String> members = new ArrayList<>();
        for (int i = 0; i < 12; i++) {
            members.add(registeredCookie(newEmail()));
        }
        List<CompletableFuture<HttpResponse<String>>> requests = new ArrayList<>();
        for (int i = 0; i < members.size(); i++) {
            requests.add(http.sendAsync(voteRequest(members.get(i), "/proposals/" + id + "/vote",
                    i < 8 ? FOR : AGAINST).build(), HttpResponse.BodyHandlers.ofString()));
        }
        for (var request : requests) {
            assertThat(request.join().statusCode()).isEqualTo(200);
        }
        assertTally(proposalWithId(id).get("tally"), 8, 4, eligible(), false);
    }

    @ParameterizedTest
    @ValueSource(strings = {"/proposals/%d", "/proposals"})
    void simultaneousFirstReadsAfterTheCloseCreateOneSnapshot(String path) throws Exception {
        long id = openProposal();
        bodyOf(vote(id, FOR), 200);
        int eligible = eligible();
        setClock(CLOSES);
        List<CompletableFuture<HttpResponse<String>>> requests = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            requests.add(http.sendAsync(request(path.formatted(id)).header("Cookie", cookie).GET().build(),
                    HttpResponse.BodyHandlers.ofString()));
        }
        for (var request : requests) {
            JsonNode body = bodyOf(request.join(), 200);
            JsonNode proposal = body.get("proposal");
            if (proposal == null) {
                for (JsonNode card : body.get("proposals")) {
                    proposal = card.get("id").asLong() == id ? card : proposal;
                }
            }
            assertThat(proposal.get("status").asText()).isEqualTo("CLOSED");
            assertTally(proposal.get("tally"), 1, 0, eligible, true);
        }
        assertThat(storedSnapshots(id)).isEqualTo(1);
    }

    /** A vote that was accepted in time but is not committed yet when the clock passes the closing moment. */
    @Test
    void aVoteInProgressAtTheCloseIsIncludedInTheFrozenResult() throws Exception {
        long id = openProposal();
        int eligible = eligible();
        CompletableFuture<HttpResponse<String>> read;
        try (Connection voter = jdbc.getDataSource().getConnection()) {
            voter.setAutoCommit(false);
            try (var lock = voter.prepareStatement("SELECT id FROM proposals WHERE id = ? FOR SHARE");
                 var insert = voter.prepareStatement(
                         "INSERT INTO votes (proposal_id, user_id, choice) SELECT ?, id, 'FOR' FROM users WHERE email = ?")) {
                lock.setLong(1, id);
                lock.execute();
                insert.setLong(1, id);
                insert.setString(2, email);
                insert.executeUpdate();
                setClock(CLOSES);
                read = http.sendAsync(request("/proposals/" + id).header("Cookie", cookie).GET().build(),
                        HttpResponse.BodyHandlers.ofString());
                assertThatThrownBy(() -> read.get(700, TimeUnit.MILLISECONDS)).isInstanceOf(TimeoutException.class);
            } finally {
                voter.commit();
                voter.setAutoCommit(true);
            }
        }
        assertTally(bodyOf(read.get(5, TimeUnit.SECONDS), 200).get("proposal").get("tally"), 1, 0, eligible, true);
    }

    /** The clock is read after waiting for the proposal, so a delayed vote cannot slip in after the close. */
    @Test
    void aVoteThatWaitedPastTheCloseIsRefused() throws Exception {
        long id = openProposal();
        CompletableFuture<HttpResponse<String>> vote;
        try (Connection closer = jdbc.getDataSource().getConnection()) {
            closer.setAutoCommit(false);
            try (var lock = closer.prepareStatement("SELECT id FROM proposals WHERE id = ? FOR UPDATE")) {
                lock.setLong(1, id);
                lock.execute();
                vote = http.sendAsync(voteRequest(cookie, "/proposals/" + id + "/vote", FOR).build(),
                        HttpResponse.BodyHandlers.ofString());
                assertThatThrownBy(() -> vote.get(700, TimeUnit.MILLISECONDS)).isInstanceOf(TimeoutException.class);
                setClock(CLOSES);
            } finally {
                closer.rollback();
                closer.setAutoCommit(true);
            }
        }
        assertEnded(vote.get(5, TimeUnit.SECONDS));
        assertThat(storedVotes(id)).isZero();
    }

    private List<Map<String, Object>> rows(long firstId, long secondId) {
        List<Map<String, Object>> rows = new ArrayList<>();
        rows.addAll(jdbc.queryForList("SELECT * FROM votes WHERE proposal_id IN (?, ?) ORDER BY 1, 2", firstId, secondId));
        rows.addAll(jdbc.queryForList("SELECT * FROM proposal_snapshots WHERE proposal_id IN (?, ?)", firstId, secondId));
        assertThat(rows).hasSizeGreaterThanOrEqualTo(2);
        return rows;
    }

    private static ServletWebServerApplicationContext startServer() {
        return (ServletWebServerApplicationContext) new SpringApplicationBuilder(Main.class).profiles("test")
                .run("--server.port=0");
    }
}
