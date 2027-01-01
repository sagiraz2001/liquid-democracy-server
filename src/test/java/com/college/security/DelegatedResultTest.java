package com.college.security;

import com.college.Main;
import com.college.utils.DbUtils;
import com.college.utils.Definitions;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.servlet.context.ServletWebServerApplicationContext;
import org.springframework.dao.DataIntegrityViolationException;

import java.net.http.HttpResponse;
import java.sql.Connection;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** What delegation does to results: live, frozen, old and after a restart. */
class DelegatedResultTest extends DelegationTestBase {

    /** The lock of DelegationRepository. If the two differ, the tests that hold it fail. */
    private static final String LOCK =
            "SELECT pg_advisory_xact_lock(hashtextextended(current_schema() || ':delegations:COMMUNITY', 0))";

    @Autowired
    private DbUtils dbUtils;

    @Test
    void myVoteHasExactlyTheDocumentedFields() throws Exception {
        Member noa = member("נועה", "מוצר ועיצוב");
        Member omer = member("עומר");
        Member yael = member("יעל", null);
        long id = openProposal();
        delegate(noa, omer);
        delegate(omer, yael);
        voteAs(omer, id, AGAINST);
        assertThat(proposalAs(noa, id).get("myVote").toString()).isEqualTo(("{\"status\":\"VOTED_DELEGATED\",\"choice\":"
                + "\"AGAINST\",\"wasEligible\":true,\"overrodeDelegation\":false,\"notCountedReason\":null,"
                + "\"stoppedByOverride\":true,\"path\":["
                + "{\"userId\":%d,\"fullName\":\"נועה\",\"department\":\"מוצר ועיצוב\",\"role\":\"YOU\",\"choice\":null},"
                + "{\"userId\":%d,\"fullName\":\"עומר\",\"department\":\"הנדסה\",\"role\":\"DECIDED\",\"choice\":\"AGAINST\"},"
                + "{\"userId\":%d,\"fullName\":\"יעל\",\"department\":null,\"role\":\"BYPASSED\",\"choice\":null}]}")
                .formatted(noa.id(), omer.id(), yael.id()));
    }

    @Test
    void aPersonalVoteOverridesTheDelegationAndCancellingRestoresIt() throws Exception {
        Member noa = member("נועה");
        Member omer = member("עומר");
        long id = openProposal();
        int eligible = eligible();
        JsonNode before = proposalAs(noa, id).get("myVote");
        assertThat(before.get("notCountedReason").asText()).isEqualTo("NO_DELEGATE");
        delegate(noa, omer);
        JsonNode waiting = proposalAs(noa, id).get("myVote");
        assertThat(waiting.get("notCountedReason").asText()).isEqualTo("CHAIN_NOT_VOTED");
        assertThat(describe(waiting)).isEqualTo("NOT_COUNTED: נועה YOU, עומר NOT_VOTED");
        voteAs(omer, id, AGAINST);

        JsonNode response = voteAs(noa, id, FOR);
        assertTotals(response.get("tally"), "1/1/1/1", eligible);
        assertThat(describe(response.get("myVote"))).isEqualTo("VOTED_DIRECT FOR: נועה YOU FOR, עומר BYPASSED");
        assertThat(response.get("myVote").get("overrodeDelegation").asBoolean()).isTrue();

        response = cancelVoteAs(noa, id);
        assertTotals(response.get("tally"), "0/0/1/2", eligible);
        assertThat(describe(response.get("myVote"))).isEqualTo("VOTED_DELEGATED AGAINST: נועה YOU, עומר DECIDED AGAINST");
        assertThat(storedDelegate(noa)).isEqualTo(omer.id()); // It was never removed
    }

    /** If readFirst is false, the first thing that happens after the close is a change of the delegations. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void laterChangesNeverReachAClosedProposal(boolean readFirst) throws Exception {
        Member noa = member("נועה");
        Member omer = member("עומר");
        Member yael = member("יעל");
        Member dan = member("דן");
        long id = openProposal();
        long stillOpen = insert("SAFETY", "COMMUNITY", NOW.minusSeconds(60), CLOSES.plusSeconds(3600));
        delegate(noa, omer);
        delegate(omer, yael);
        voteAs(yael, id, FOR);
        voteAs(yael, stillOpen, FOR);
        voteAs(dan, id, AGAINST);
        int eligible = eligible();
        setClock(CLOSES);
        if (readFirst) {
            proposalAs(noa, id);
        }
        cancelDelegation(omer);
        delegate(noa, dan);
        setClock(CLOSES.plusSeconds(5));
        Member late = member("מאוחר");
        delegate(late, yael);

        assertTotals(proposalAs(noa, id).get("tally"), "1/3/1/1", eligible);
        assertThat(describe(proposalAs(noa, id).get("myVote")))
                .isEqualTo("VOTED_DELEGATED FOR: נועה YOU, עומר FORWARDED, יעל DECIDED FOR");
        assertThat(describe(proposalAs(omer, id).get("myVote"))).isEqualTo("VOTED_DELEGATED FOR: עומר YOU, יעל DECIDED FOR");
        assertThat(storedResolutions(id)).isEqualTo(eligible);
        JsonNode lateVote = proposalAs(late, id).get("myVote");
        assertThat(lateVote).isEqualTo(json.readTree("""
                {"status":"NOT_COUNTED","choice":null,"wasEligible":false,"overrodeDelegation":false,
                 "notCountedReason":"REGISTERED_AFTER_CLOSE","stoppedByOverride":false,"path":[]}"""));

        // The open proposal follows every change at once.
        assertTotals(proposalAs(noa, stillOpen).get("tally"), "1/2/0/0", eligible + 1);
        assertThat(describe(proposalAs(noa, stillOpen).get("myVote"))).isEqualTo("NOT_COUNTED: נועה YOU, דן NOT_VOTED");

        // Frozen rows are read and never calculated again, and the list shows the same.
        JsonNode frozen = proposalAs(noa, id);
        jdbc.update("DELETE FROM delegations WHERE delegator_id = ?", noa.id());
        jdbc.update("UPDATE votes SET choice = 'AGAINST' WHERE proposal_id = ?", id);
        assertThat(proposalAs(noa, id)).isEqualTo(frozen);
        bodyOf(get(noa, "/proposals"), 200).get("proposals").forEach(card -> {
            if (card.get("id").asLong() == id) {
                assertThat(card).isEqualTo(frozen);
            }
        });
    }

    /** 3 and 63 proposals in all statuses, with chains, personal votes and newly closed proposals. */
    @Test
    void theListNeedsTheSameNumberOfQueriesAndCountsEveryCard() throws Exception {
        Member noa = member("נועה");
        Member omer = member("עומר");
        Member yael = member("יעל");
        delegate(noa, omer);
        delegate(omer, yael);
        List<Long> open = new ArrayList<>();
        List<Long> closed = new ArrayList<>();
        insertOneOfEachStatus(yael, open, closed);
        long few = statementsOf(() -> get(noa, "/proposals"));
        for (int i = 0; i < 20; i++) {
            insertOneOfEachStatus(yael, open, closed);
        }
        assertThat(statementsOf(() -> get(noa, "/proposals"))).isEqualTo(few).isBetween(1L, 16L); // Also freezes
        assertThat(statementsOf(() -> get(noa, "/proposals"))).isBetween(1L, 8L); // Every later time
        int checked = 0;
        for (JsonNode card : bodyOf(get(noa, "/proposals"), 200).get("proposals")) {
            boolean isClosed = closed.contains(card.get("id").asLong());
            if (isClosed || open.contains(card.get("id").asLong())) {
                assertTotals(card.get("tally"), "1/3/0/0", isClosed ? eligible(NOW.minusSeconds(1)) : eligible());
                assertThat(describe(card.get("myVote"))).isEqualTo("VOTED_DELEGATED FOR: נועה YOU, עומר FORWARDED, יעל DECIDED FOR");
                checked++;
            }
        }
        assertThat(checked).isEqualTo(42);
    }

    private void insertOneOfEachStatus(Member voter, List<Long> open, List<Long> closed) {
        insert("SAFETY", "COMMUNITY", NOW.plusSeconds(60), CLOSES);
        open.add(insert("SAFETY", "COMMUNITY", NOW.minusSeconds(60), CLOSES));
        closed.add(insert("SAFETY", "COMMUNITY", NOW.minusSeconds(60), NOW.minusSeconds(1)));
        for (Long id : List.of(open.get(open.size() - 1), closed.get(closed.size() - 1))) {
            jdbc.update("INSERT INTO votes (proposal_id, user_id, choice) VALUES (?, ?, 'FOR')", id, voter.id());
        }
        jdbc.update("UPDATE users SET created_at = ? WHERE email LIKE ?", Timestamp.from(NOW.minusSeconds(3600)), "%" + TEST_DOMAIN);
    }

    /** Stage 3 froze only the totals. */
    @Test
    void aProposalFrozenByStageThreeShowsThePersonalVote() throws Exception {
        Member voter = member("נועה");
        Member silent = member("עומר");
        delegate(silent, voter); // Not part of what stage 3 stored, so it must not appear
        long id = insert("SAFETY", "COMMUNITY", NOW.minusSeconds(60), NOW.plusSeconds(60));
        jdbc.update("INSERT INTO votes (proposal_id, user_id, choice) VALUES (?, ?, 'FOR')", id, voter.id());
        jdbc.update("INSERT INTO proposal_snapshots VALUES (?, 1, 1, 0, 0, 1, 2, ?)", id, Timestamp.from(NOW));
        setClock(NOW.plusSeconds(61));
        Member late = member("מאוחר");

        for (Member viewer : List.of(voter, silent, late)) {
            JsonNode proposal = proposalAs(viewer, id);
            assertThat(proposal.get("tally")).isEqualTo(json.readTree("""
                    {"forDirect":1,"forTotal":1,"againstDirect":0,"againstTotal":0,"notCounted":1,"eligibleVoters":2,"isFinal":true}"""));
            bodyOf(get(viewer, "/proposals"), 200).get("proposals").forEach(card -> {
                if (card.get("id").asLong() == id) {
                    assertThat(card).isEqualTo(proposal);
                }
            });
        }
        assertThat(describe(proposalAs(voter, id).get("myVote"))).isEqualTo("VOTED_DIRECT FOR: ");
        assertThat(describe(proposalAs(silent, id).get("myVote"))).isEqualTo("NOT_COUNTED: ");
        assertThat(proposalAs(silent, id).get("myVote").get("wasEligible").asBoolean()).isTrue();
        assertThat(proposalAs(silent, id).get("myVote").get("notCountedReason").asText()).isEqualTo("NO_DELEGATE");
        assertThat(proposalAs(late, id).get("myVote").get("notCountedReason").asText()).isEqualTo("REGISTERED_AFTER_CLOSE");
        assertThat(storedResolutions(id)).isZero();
    }

    /** Accepted before the close, but not committed yet when the clock passes it. */
    @Test
    void aDelegationInProgressAtTheCloseIsIncluded() throws Exception {
        Member noa = member("נועה");
        Member omer = member("עומר");
        long id = openProposal();
        voteAs(omer, id, FOR);
        CompletableFuture<HttpResponse<String>> read;
        try (Connection delegating = jdbc.getDataSource().getConnection()) {
            delegating.setAutoCommit(false);
            try (var statement = delegating.createStatement()) {
                statement.execute(LOCK);
                statement.execute("INSERT INTO delegations (delegator_id, delegate_id) VALUES (" + noa.id() + ", " + omer.id() + ")");
                setClock(CLOSES);
                read = http.sendAsync(request("/proposals/" + id).header("Cookie", noa.cookie()).GET().build(),
                        HttpResponse.BodyHandlers.ofString());
                assertThatThrownBy(() -> read.get(700, TimeUnit.MILLISECONDS)).isInstanceOf(TimeoutException.class);
            } finally {
                delegating.commit();
                delegating.setAutoCommit(true);
            }
        }
        JsonNode proposal = bodyOf(read.get(5, TimeUnit.SECONDS), 200).get("proposal");
        assertTotals(proposal.get("tally"), "1/2/0/0", eligible());
        assertThat(describe(proposal.get("myVote"))).isEqualTo("VOTED_DELEGATED FOR: נועה YOU, עומר DECIDED FOR");
    }

    @Test
    void aDelegationThatWaitedPastTheCloseDoesNotReachTheResult() throws Exception {
        Member noa = member("נועה");
        Member omer = member("עומר");
        long id = openProposal();
        voteAs(omer, id, FOR);
        CompletableFuture<HttpResponse<String>> change;
        try (Connection other = jdbc.getDataSource().getConnection()) {
            other.setAutoCommit(false);
            try (var statement = other.createStatement()) {
                statement.execute(LOCK);
                change = http.sendAsync(delegateRequest(noa.cookie(), "{\"delegateId\":" + omer.id() + "}").build(),
                        HttpResponse.BodyHandlers.ofString());
                assertThatThrownBy(() -> change.get(700, TimeUnit.MILLISECONDS)).isInstanceOf(TimeoutException.class);
                setClock(CLOSES);
            } finally {
                other.rollback();
                other.setAutoCommit(true);
            }
        }
        assertThat(change.get(5, TimeUnit.SECONDS).statusCode()).isEqualTo(200);
        assertTotals(proposalAs(noa, id).get("tally"), "1/1/0/0", eligible());
        assertThat(describe(proposalAs(noa, id).get("myVote"))).isEqualTo("NOT_COUNTED: נועה YOU");
    }

    /** The change waits while one closed proposal is being frozen, and meanwhile a second one closes. */
    @Test
    void aProposalThatClosesWhileAnotherOneIsFrozenDoesNotGetTheDelegation() throws Exception {
        Member noa = member("נועה");
        Member omer = member("עומר");
        Instant secondCloses = NOW.plusSeconds(10);
        long first = insert("SAFETY", "COMMUNITY", NOW.minusSeconds(60), NOW.minusSeconds(1));
        long second = insert("SAFETY", "COMMUNITY", NOW.minusSeconds(60), secondCloses);
        voteAs(omer, second, FOR);
        CompletableFuture<HttpResponse<String>> change;
        try (Connection voting = jdbc.getDataSource().getConnection()) {
            voting.setAutoCommit(false);
            try (var statement = voting.createStatement()) {
                statement.execute("SELECT 1 FROM proposals WHERE id = " + first + " FOR SHARE");
                change = http.sendAsync(delegateRequest(noa.cookie(), "{\"delegateId\":" + omer.id() + "}").build(),
                        HttpResponse.BodyHandlers.ofString());
                assertThatThrownBy(() -> change.get(700, TimeUnit.MILLISECONDS)).isInstanceOf(TimeoutException.class);
                setClock(secondCloses);
            } finally {
                voting.rollback();
                voting.setAutoCommit(true);
            }
        }
        assertThat(change.get(5, TimeUnit.SECONDS).statusCode()).isEqualTo(200);
        assertTotals(proposalAs(noa, second).get("tally"), "1/1/0/0", eligible(secondCloses));
        assertThat(describe(proposalAs(noa, second).get("myVote"))).isEqualTo("NOT_COUNTED: נועה YOU");
    }

    /** Ten rounds of two members who choose each other, and ten of three in a circle, all at the same moment. */
    @ParameterizedTest
    @ValueSource(ints = {2, 3})
    void simultaneousChoicesNeverStoreACycle(int size) throws Exception {
        List<Member> circle = new ArrayList<>();
        for (int i = 0; i < size; i++) {
            circle.add(member("חבר " + i));
        }
        for (int round = 0; round < 10; round++) {
            List<CompletableFuture<HttpResponse<String>>> requests = new ArrayList<>();
            for (int i = 0; i < 4 * size; i++) { // More requests than database connections for three members
                Member from = circle.get(i % size);
                Member to = circle.get((i + 1) % size);
                requests.add(http.sendAsync(delegateRequest(from.cookie(), "{\"delegateId\":" + to.id() + "}").build(),
                        HttpResponse.BodyHandlers.ofString()));
            }
            List<Integer> statuses = requests.stream().map(CompletableFuture::join).map(HttpResponse::statusCode).toList();
            assertThat(statuses).containsOnly(200, 409).filteredOn(status -> status == 409).hasSize(4);
            assertThat(circle.stream().filter(member -> storedDelegate(member) != null).count()).isEqualTo(size - 1);
            for (Member member : circle) {
                assertThat(delegations(member).get("outgoingChain").size()).isLessThan(size);
                cancelDelegation(member);
            }
        }
    }

    /** First readers and delegation changes together at the closing moment: no deadlock, and one truth for all. */
    @Test
    void closingVotingAndDelegatingTogetherGiveOneResult() throws Exception {
        Member noa = member("נועה");
        Member omer = member("עומר");
        delegate(noa, omer);
        for (int round = 0; round < 5; round++) {
            Instant closes = NOW.plusSeconds(60 + round);
            long id = insert("SAFETY", "COMMUNITY", NOW.minusSeconds(60), closes);
            voteAs(omer, id, FOR);
            setClock(closes);
            List<CompletableFuture<HttpResponse<String>>> requests = new ArrayList<>();
            for (int i = 0; i < 5; i++) {
                requests.add(http.sendAsync(request("/proposals").header("Cookie", noa.cookie()).GET().build(), HttpResponse.BodyHandlers.ofString()));
                requests.add(http.sendAsync(request("/delegations/me").header("Cookie", noa.cookie()).DELETE().build(), HttpResponse.BodyHandlers.ofString()));
                requests.add(http.sendAsync(delegateRequest(noa.cookie(), "{\"delegateId\":" + omer.id() + "}").build(), HttpResponse.BodyHandlers.ofString()));
                requests.add(http.sendAsync(request("/proposals/" + id).header("Cookie", noa.cookie()).GET().build(), HttpResponse.BodyHandlers.ofString()));
            }
            assertThat(requests.stream().map(CompletableFuture::join).map(HttpResponse::statusCode)).containsOnly(200);
            assertTotals(proposalAs(noa, id).get("tally"), "1/2/0/0", eligible(closes));
            assertThat(describe(proposalAs(noa, id).get("myVote"))).isEqualTo("VOTED_DELEGATED FOR: נועה YOU, עומר DECIDED FOR");
            setClock(NOW);
            delegate(noa, omer);
        }
    }

    /** Two complete servers, one after the other, on the same database and with the real clock. */
    @Test
    void delegationsAndFrozenPathsSurviveAServerRestart() throws Exception {
        int testServerPort = port;
        try {
            Member noa;
            Member omer;
            long open;
            long closed;
            List<JsonNode> before;
            try (var first = startServer()) {
                port = first.getWebServer().getPort();
                noa = member("נועה");
                omer = member("עומר");
                delegate(noa, omer);
                open = published(openUntil(Instant.now().plusSeconds(3600))).get("id").asLong();
                closed = published(openUntil(Instant.now().plusSeconds(3600))).get("id").asLong();
                voteAs(omer, open, FOR);
                voteAs(omer, closed, AGAINST);
                jdbc.update("UPDATE proposals SET opens_at = NOW() - INTERVAL '1 hour', closes_at = NOW() WHERE id = ?", closed);
                before = List.of(proposalAs(noa, open), proposalAs(noa, closed), withoutTime(delegations(noa)), withoutTime(delegations(omer)));
                assertThat(describe(before.get(1).get("myVote"))).isEqualTo("VOTED_DELEGATED AGAINST: נועה YOU, עומר DECIDED AGAINST");
            }
            try (var second = startServer()) {
                port = second.getWebServer().getPort();
                assertThat(List.of(proposalAs(noa, open), proposalAs(noa, closed), withoutTime(delegations(noa)),
                        withoutTime(delegations(omer)))).isEqualTo(before);
            }
        } finally {
            port = testServerPort;
        }
    }

    @Test
    void creatingTheTablesAgainKeepsTheDataAndAddsNothingElsewhere() throws Exception {
        Member noa = member("נועה");
        delegate(noa, member("עומר"));
        long closed = insert("SAFETY", "COMMUNITY", NOW.minusSeconds(60), NOW.plusSeconds(1));
        setClock(NOW.plusSeconds(1));
        proposalAs(noa, closed);
        String rows = "SELECT * FROM proposal_vote_resolutions WHERE proposal_id = ? ORDER BY user_id";
        List<Map<String, Object>> before = jdbc.queryForList(rows, closed);
        Long delegate = storedDelegate(noa);
        dbUtils.run(null);
        dbUtils.run(null);
        assertThat(jdbc.queryForList(rows, closed)).isEqualTo(before).isNotEmpty();
        assertThat(storedDelegate(noa)).isEqualTo(delegate).isNotNull();
        for (String table : List.of("delegations", "proposal_vote_resolutions")) {
            assertThat(jdbc.queryForList("SELECT schemaname FROM pg_tables WHERE tablename = ?", String.class, table))
                    .contains(Definitions.TEAM_NAME).doesNotContain("public");
        }
        assertThat(jdbc.queryForList("SELECT indexname FROM pg_indexes WHERE schemaname = ? AND tablename = 'delegations'",
                String.class, Definitions.TEAM_NAME)).contains("idx_delegations_delegate_id");
    }

    @Test
    void theDatabaseItselfRejectsInvalidRows() throws Exception {
        Member noa = member("נועה");
        Member omer = member("עומר");
        delegate(noa, omer);
        long id = openProposal();
        String delegation = "INSERT INTO delegations (delegator_id, delegate_id) VALUES (?, ?)";
        assertRejectedByDatabase(delegation, noa.id(), omer.id()); // A second delegate
        assertRejectedByDatabase(delegation, omer.id(), omer.id());
        assertRejectedByDatabase(delegation, omer.id(), 999_999_999_999L);
        String resolution = """
                INSERT INTO proposal_vote_resolutions (proposal_id, user_id, status, choice, path_json, finalized_at)
                VALUES (?, ?, ?, ?, '[]', NOW())""";
        assertRejectedByDatabase(resolution, id, noa.id(), "OTHER", "FOR");
        assertRejectedByDatabase(resolution, id, noa.id(), "VOTED_DIRECT", "MAYBE");
    }

    private void assertRejectedByDatabase(String sql, Object... values) {
        assertThatThrownBy(() -> jdbc.update(sql, values)).isInstanceOf(DataIntegrityViolationException.class);
    }

    private static JsonNode withoutTime(JsonNode state) {
        ((ObjectNode) state).remove("serverTime");
        return state;
    }

    private static ServletWebServerApplicationContext startServer() {
        return (ServletWebServerApplicationContext) new SpringApplicationBuilder(Main.class).profiles("test")
                .run("--server.port=0");
    }
}
