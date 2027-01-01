package com.college.security;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.databind.JsonNode;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;

import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/** Votes over real HTTP. The database may hold other members, so the number of eligible voters is always asked for. */
abstract class VoteTestBase extends ProposalTestBase {

    static final Instant CLOSES = NOW.plusSeconds(3600);
    static final String FOR = "{\"choice\":\"FOR\"}";
    static final String AGAINST = "{\"choice\":\"AGAINST\"}";

    /** Open since a minute ago, for another hour. */
    long openProposal() {
        return insert("SAFETY", "COMMUNITY", NOW.minusSeconds(60), CLOSES);
    }

    HttpResponse<String> vote(long id, String body) throws Exception {
        return vote(cookie, "/proposals/" + id + "/vote", body);
    }

    HttpResponse<String> vote(String cookie, String path, String body) throws Exception {
        return send(voteRequest(cookie, path, body));
    }

    HttpRequest.Builder voteRequest(String cookie, String path, String body) {
        return request(path).header("Cookie", cookie).header("Content-Type", "application/json")
                .PUT(HttpRequest.BodyPublishers.ofString(body));
    }

    HttpResponse<String> cancelVote(long id) throws Exception {
        return cancelVote(cookie, "/proposals/" + id + "/vote");
    }

    HttpResponse<String> cancelVote(String cookie, String path) throws Exception {
        return send(request(path).header("Cookie", cookie).DELETE());
    }

    JsonNode proposalWithId(long id) throws Exception {
        return bodyOf(get("/proposals/" + id), 200).get("proposal");
    }

    /** Community members who registered before the closing time: the only ones who could ever vote. */
    int eligible(Instant closesAt) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM users WHERE scope = 'COMMUNITY' AND created_at < ?",
                Integer.class, Timestamp.from(closesAt));
    }

    int eligible() {
        return eligible(CLOSES);
    }

    int storedVotes(long proposalId) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM votes WHERE proposal_id = ?", Integer.class, proposalId);
    }

    int storedSnapshots(long proposalId) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM proposal_snapshots WHERE proposal_id = ?",
                Integer.class, proposalId);
    }

    /** Exactly these fields and numbers. Without delegations, every total equals its direct votes. */
    static void assertTally(JsonNode tally, int votesFor, int votesAgainst, int eligible, boolean isFinal) {
        assertThat(tally.toString()).isEqualTo(("{\"forDirect\":%d,\"forTotal\":%d,\"againstDirect\":%d,"
                + "\"againstTotal\":%d,\"notCounted\":%d,\"eligibleVoters\":%d,\"isFinal\":%b}").formatted(votesFor,
                votesFor, votesAgainst, votesAgainst, eligible - votesFor - votesAgainst, eligible, isFinal));
        assertInvariant(tally);
    }

    static void assertInvariant(JsonNode tally) {
        assertThat(tally.get("forTotal").asInt() + tally.get("againstTotal").asInt() + tally.get("notCounted").asInt())
                .isEqualTo(tally.get("eligibleVoters").asInt());
        assertThat(Stream.of("forDirect", "forTotal", "againstDirect", "againstTotal", "notCounted", "eligibleVoters")
                .map(field -> tally.get(field).asInt())).allMatch(count -> count >= 0);
    }

    /**
     * The own vote of a member without a delegate, with exactly these fields. choice is FOR, AGAINST, or null for
     * a member who has not voted.
     */
    static void assertMyVote(JsonNode myVote, String choice) {
        String quoted = choice == null ? "null" : "\"" + choice + "\"";
        assertThat(myVote.toString()).startsWith(("{\"status\":\"%s\",\"choice\":%s,\"wasEligible\":true,"
                + "\"overrodeDelegation\":false,\"notCountedReason\":%s,\"stoppedByOverride\":false,\"path\":[{\"userId\":")
                .formatted(choice == null ? "NOT_COUNTED" : "VOTED_DIRECT", quoted, choice == null ? "\"NO_DELEGATE\"" : "null"))
                .endsWith("\"role\":\"YOU\",\"choice\":" + quoted + "}]}");
        assertThat(myVote.get("path")).hasSize(1);
    }

    /** Like every 400, but with another status and code: the message is in Hebrew only. */
    static void assertRefused(HttpResponse<String> response, int status, int errorCode, String message) {
        assertThat(response.body()).isEqualTo("{\"success\":false,\"errorCode\":" + errorCode
                + ",\"message\":\"" + message + "\"}");
        assertThat(response.statusCode()).isEqualTo(status);
        assertThat(response.headers().firstValue("Content-Type").orElse("")).startsWith("application/json");
    }

    static void assertNotStarted(HttpResponse<String> response) {
        assertRefused(response, 409, 11, "ההצבעה טרם נפתחה.");
    }

    static void assertEnded(HttpResponse<String> response) {
        assertRefused(response, 409, 12, "מועד ההצבעה הסתיים ולא ניתן לשנות את הקול.");
    }

    /** Registers a member and moves them to another scope, which the API cannot do. */
    String cookieOfMemberIn(String scope) throws Exception {
        String member = newEmail();
        String memberCookie = registeredCookie(member);
        jdbc.update("UPDATE users SET scope = ? WHERE email = ?", scope, member);
        return memberCookie;
    }

    static Map<String, Object> openUntil(Instant closesAt) {
        Map<String, Object> body = proposalWith("openNow", true);
        body.put("closesAt", closesAt.toString());
        return body;
    }

    /** Every statement of the server goes through JdbcTemplate, which logs it at DEBUG level. */
    static long statementsOf(Callable<?> request) throws Exception {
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
