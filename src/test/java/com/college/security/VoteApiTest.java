package com.college.security;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;

import java.net.http.HttpRequest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class VoteApiTest extends VoteTestBase {

    @Test
    void aVoteIsCountedOnce() throws Exception {
        long id = openProposal();
        int eligible = eligible();
        JsonNode response = bodyOf(vote(id, FOR), 200);

        assertThat(response.properties()).extracting(Map.Entry::getKey).containsExactlyInAnyOrder("success",
                "errorCode", "proposalId", "status", "tally", "myVote", "serverTime");
        assertThat(response.get("success").asBoolean()).isTrue();
        assertThat(response.get("proposalId").asLong()).isEqualTo(id);
        assertThat(response.get("status").asText()).isEqualTo("OPEN");
        assertThat(response.get("serverTime").asText()).isEqualTo("2027-01-01T10:00:00Z");
        assertTally(response.get("tally"), 1, 0, eligible, false);
        assertMyVote(response.get("myVote"), "FOR");

        JsonNode proposal = proposalWithId(id);
        assertThat(proposal.get("tally")).isEqualTo(response.get("tally"));
        assertThat(proposal.get("myVote")).isEqualTo(response.get("myVote"));
        assertThat(jdbc.queryForMap("SELECT choice, updated_at FROM votes WHERE proposal_id = ?", id))
                .containsEntry("choice", "FOR").containsEntry("updated_at", java.sql.Timestamp.from(NOW));
    }

    @Test
    void switchingMovesTheVoteAndNeverCountsItTwice() throws Exception {
        long id = openProposal();
        int eligible = eligible();
        for (String choice : List.of("FOR", "AGAINST", "FOR", "FOR", "AGAINST", "AGAINST", "FOR")) {
            JsonNode response = bodyOf(vote(id, "{\"choice\":\"" + choice + "\"}"), 200);
            boolean isFor = choice.equals("FOR");
            assertTally(response.get("tally"), isFor ? 1 : 0, isFor ? 0 : 1, eligible, false);
            assertMyVote(response.get("myVote"), choice);
            assertThat(storedVotes(id)).isEqualTo(1);
        }
    }

    @Test
    void cancellingRemovesOnlyTheOwnVoteAndCanBeRepeated() throws Exception {
        long id = openProposal();
        String other = registeredCookie(newEmail());
        int eligible = eligible();
        JsonNode untouched = bodyOf(cancelVote(id), 200); // Before any vote
        assertTally(untouched.get("tally"), 0, 0, eligible, false);
        assertMyVote(untouched.get("myVote"), null);

        bodyOf(vote(other, "/proposals/" + id + "/vote", AGAINST), 200);
        bodyOf(vote(id, FOR), 200);
        for (int i = 0; i < 2; i++) {
            JsonNode response = bodyOf(cancelVote(id), 200);
            assertThat(response.get("proposalId").asLong()).isEqualTo(id);
            assertThat(response.get("status").asText()).isEqualTo("OPEN");
            assertTally(response.get("tally"), 0, 1, eligible, false);
            assertMyVote(response.get("myVote"), null);
            assertThat(storedVotes(id)).isEqualTo(1);
        }
        assertMyVote(bodyOf(vote(id, FOR), 200).get("myVote"), "FOR"); // Voting again is allowed
    }

    @ParameterizedTest
    @CsvSource({"-60000", "-1"})
    void votingBeforeTheOpeningIsRefused(long millis) throws Exception {
        long id = insert("SAFETY", "COMMUNITY", NOW, CLOSES);
        setClock(NOW.plusMillis(millis));
        assertNotStarted(vote(id, FOR));
        assertNotStarted(cancelVote(id));
        assertThat(storedVotes(id)).isZero();
        assertTally(proposalWithId(id).get("tally"), 0, 0, eligible(), false);
    }

    @Test
    void votingIsAllowedFromTheOpeningToTheLastMillisecond() throws Exception {
        long id = insert("SAFETY", "COMMUNITY", NOW, CLOSES);
        bodyOf(vote(id, FOR), 200); // Exactly at opensAt
        assertThat(storedVotes(id)).isEqualTo(1);
        setClock(CLOSES.minusMillis(1));
        assertTally(bodyOf(vote(id, AGAINST), 200).get("tally"), 0, 1, eligible(), false);
        assertTally(bodyOf(cancelVote(id), 200).get("tally"), 0, 0, eligible(), false);
        bodyOf(vote(id, FOR), 200);
        setClock(CLOSES.minusNanos(1)); // Less than a millisecond before
        bodyOf(vote(id, FOR), 200);
    }

    @ParameterizedTest
    @ValueSource(longs = {0, 1, 1000, 86_400_000})
    void votingFromTheClosingMomentIsRefusedAndTheVoteStays(long millis) throws Exception {
        long id = openProposal();
        bodyOf(vote(id, FOR), 200);
        Map<String, Object> stored = jdbc.queryForMap("SELECT * FROM votes WHERE proposal_id = ?", id);
        setClock(CLOSES.plusMillis(millis));
        assertEnded(vote(id, AGAINST));
        assertEnded(cancelVote(id));
        assertThat(jdbc.queryForMap("SELECT * FROM votes WHERE proposal_id = ?", id)).isEqualTo(stored);
        JsonNode proposal = proposalWithId(id);
        assertTally(proposal.get("tally"), 1, 0, eligible(), true);
        assertMyVote(proposal.get("myVote"), "FOR");
    }

    @Test
    void everyCardInTheListHasItsTallyAndTheCallersOwnVote() throws Exception {
        long open = openProposal();
        long scheduled = insert("GENERAL", "COMMUNITY", NOW.plusSeconds(60), CLOSES);
        long closing = insert("WELFARE", "COMMUNITY", NOW.minusSeconds(60), NOW.plusSeconds(10));
        String cookieA = cookie;
        String cookieB = registeredCookie(newEmail());
        bodyOf(vote(cookieA, "/proposals/" + open + "/vote", FOR), 200);
        bodyOf(vote(cookieB, "/proposals/" + open + "/vote", AGAINST), 200);
        bodyOf(vote(cookieB, "/proposals/" + closing + "/vote", FOR), 200);
        setClock(NOW.plusSeconds(10));
        int eligibleAtClose = eligible(NOW.plusSeconds(10));

        Map<String, List<String>> expectedVotes = Map.of(cookieA, java.util.Arrays.asList("FOR", null, null),
                cookieB, java.util.Arrays.asList("AGAINST", null, "FOR"));
        for (String viewer : List.of(cookieA, cookieB)) {
            cookie = viewer;
            assertThat(listedIds("", List.of(open, scheduled, closing))).containsExactly(open, scheduled, closing);
            Map<Long, JsonNode> cards = cards("");
            assertTally(cards.get(open).get("tally"), 1, 1, eligible(), false);
            assertTally(cards.get(scheduled).get("tally"), 0, 0, eligible(), false);
            assertTally(cards.get(closing).get("tally"), 1, 0, eligibleAtClose, true);
            assertMyVote(cards.get(open).get("myVote"), expectedVotes.get(viewer).get(0));
            assertMyVote(cards.get(scheduled).get("myVote"), expectedVotes.get(viewer).get(1));
            assertMyVote(cards.get(closing).get("myVote"), expectedVotes.get(viewer).get(2));
            for (long id : List.of(open, scheduled, closing)) {
                assertThat(proposalWithId(id)).isEqualTo(cards.get(id)); // One proposal is exactly its card
            }
            assertThat(cards("?status=CLOSED").get(closing)).isEqualTo(cards.get(closing));
        }
        assertThat(storedSnapshots(closing)).isEqualTo(1);
        assertThat(storedSnapshots(open) + storedSnapshots(scheduled)).isZero();
    }

    /** The number of SQL statements must not depend on the number of proposals. */
    @Test
    void theListNeedsTheSameNumberOfQueriesForAnyNumberOfProposals() throws Exception {
        insertOneOfEachStatus();
        long few = statementsOf(() -> get("/proposals"));
        for (int i = 0; i < 20; i++) {
            insertOneOfEachStatus();
        }
        long manyWithNewlyClosed = statementsOf(() -> get("/proposals"));
        long many = statementsOf(() -> get("/proposals"));
        assertThat(few).isBetween(1L, 15L);
        assertThat(manyWithNewlyClosed).isEqualTo(few);
        assertThat(many).isLessThanOrEqualTo(few);
    }

    @ParameterizedTest
    @ValueSource(strings = {"{\"choice\":\"MAYBE\"}", "{\"choice\":\"for\"}", "{\"choice\":\"\"}", "{\"choice\":null}",
            "{}", "{\"choice\":\" FOR\"}", "{\"choice\":\"FOR\\u0000\"}", "{\"choice\":0}", "{\"choice\":true}",
            "{\"choice\":[\"FOR\"]}", "{\"choice\":{}}", "{\"vote\":\"FOR\"}", "", "null", "[]", "FOR", "\"FOR\"", "{",
            "{\"choice\":\"FOR\"", "{'choice':'FOR'}"})
    void invalidChoiceOrBodyIsInvalid(String body) throws Exception {
        long id = openProposal();
        assertInvalid(vote(id, body));
        assertThat(storedVotes(id)).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"abc", "0", "-1", "+1", "1.5", "1e3", "%20", "%D9%A3", "null", "99999999999999999999",
            "9223372036854775808", "1%27%20OR%201=1"})
    void malformedIdIsInvalid(String id) throws Exception {
        assertInvalid(vote(cookie, "/proposals/" + id + "/vote", FOR));
        assertInvalid(cancelVote(cookie, "/proposals/" + id + "/vote"));
        assertInvalid(get("/proposals/" + id + "/stream"));
    }

    @Test
    void unknownProposalIsNotFound() throws Exception {
        String path = "/proposals/999999999999999999";
        assertRejected(vote(cookie, path + "/vote", FOR), 404, 9);
        assertRejected(cancelVote(cookie, path + "/vote"), 404, 9);
        assertRejected(get(path + "/stream"), 404, 9);
    }

    @Test
    void otherMethodsAndContentTypesAreRefused() throws Exception {
        String path = "/proposals/" + openProposal() + "/vote";
        assertRejected(get(path), 405, 3);
        for (String method : List.of("POST", "PATCH")) {
            assertRejected(send(request(path).header("Cookie", cookie).header("Content-Type", "application/json")
                    .method(method, HttpRequest.BodyPublishers.ofString(FOR))), 405, 3);
        }
        assertRejected(send(request(path).header("Cookie", cookie).header("Content-Type", "text/plain")
                .PUT(HttpRequest.BodyPublishers.ofString(FOR))), 415, 3);
    }

    private void insertOneOfEachStatus() {
        insert("SAFETY", "COMMUNITY", NOW.minusSeconds(60), CLOSES);
        insert("SAFETY", "COMMUNITY", NOW.plusSeconds(60), CLOSES);
        insert("SAFETY", "COMMUNITY", NOW.minusSeconds(60), NOW.minusSeconds(1));
    }

    private Map<Long, JsonNode> cards(String query) throws Exception {
        Map<Long, JsonNode> cards = new HashMap<>();
        for (JsonNode card : bodyOf(get("/proposals" + query), 200).get("proposals")) {
            assertInvariant(card.get("tally"));
            cards.put(card.get("id").asLong(), card);
        }
        return cards;
    }

    /** Every statement of the server goes through JdbcTemplate, which logs it at DEBUG level. */
    private static long statementsOf(java.util.concurrent.Callable<?> request) throws Exception {
        Logger logger = (Logger) LoggerFactory.getLogger(JdbcTemplate.class);
        Level level = logger.getLevel();
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.setLevel(Level.DEBUG);
        logger.setAdditive(false);
        logger.addAppender(appender);
        try {
            request.call();
            return new ArrayList<>(appender.list).stream()
                    .filter(event -> event.getMessage().contains("Executing") && event.getMessage().contains("[")).count();
        } finally {
            logger.detachAppender(appender);
            logger.setAdditive(true);
            logger.setLevel(level);
        }
    }
}
