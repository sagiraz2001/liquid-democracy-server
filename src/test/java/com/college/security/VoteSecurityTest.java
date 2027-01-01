package com.college.security;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import java.net.URLEncoder;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

@ExtendWith(OutputCaptureExtension.class)
class VoteSecurityTest extends VoteTestBase {

    @Test
    void votingAndWatchingNeedAValidSession() throws Exception {
        long id = openProposal();
        String path = "/proposals/" + id;
        String expired = registeredCookie(newEmail());
        jdbc.update("""
                UPDATE tokens SET expires_at = NOW() - INTERVAL '1 second'
                WHERE token_hash = encode(sha256(?::bytea), 'hex')""", expired.substring("session_token=".length()));
        String revoked = registeredCookie(newEmail());
        logout(revoked);
        for (String attacker : List.of("other=1", "session_token=", "session_token=forged", "session_token=%u0041",
                cookie + "x", expired, revoked)) {
            assertRejected(vote(attacker, path + "/vote", FOR), 401, 8);
            assertRejected(cancelVote(attacker, path + "/vote"), 401, 8);
            assertRejected(stream(attacker, path), 401, 8);
            // Nothing about the input is revealed before the session is checked.
            assertRejected(vote(attacker, "/proposals/abc/vote", "{}"), 401, 8);
            assertRejected(cancelVote(attacker, "/proposals/abc/vote"), 401, 8);
            assertRejected(stream(attacker, "/proposals/abc"), 401, 8);
        }
        assertRejected(send(request(path + "/vote").header("Authorization", "Bearer " + cookie)
                .header("Content-Type", "application/json").PUT(HttpRequest.BodyPublishers.ofString(FOR))), 401, 8);
        assertRejected(send(request(path + "/vote").DELETE()), 401, 8);
        assertRejected(send(request(path + "/stream").GET()), 401, 8);
        assertThat(storedVotes(id)).isZero();
    }

    @Test
    void privilegedFieldsInTheBodyAreIgnored() throws Exception {
        long id = openProposal();
        long otherProposal = openProposal();
        String victim = newEmail();
        long victimId = userIn(register(victim, PASSWORD)).get("id").asLong();
        int eligible = eligible();
        String body = json.writeValueAsString(Map.of("choice", "FOR", "userId", victimId, "user_id", victimId,
                "voterId", victimId, "proposalId", otherProposal, "scope", "SIMULATION", "isFinal", true,
                "status", "CLOSED", "weight", 1000, "tally", Map.of("forTotal", 1000)));
        JsonNode response = bodyOf(vote(cookie, "/proposals/" + id + "/vote?userId=" + victimId, body), 200);
        assertTally(response.get("tally"), 1, 0, eligible, false);
        assertThat(response.get("status").asText()).isEqualTo("OPEN");
        long ownId = userIn(me(cookie)).get("id").asLong();
        assertThat(jdbc.queryForList("SELECT user_id FROM votes WHERE proposal_id IN (?, ?)", Long.class, id, otherProposal))
                .containsExactly(ownId);

        // Nobody can cancel another member's vote.
        String attacker = registeredCookie(newEmail());
        bodyOf(send(request("/proposals/" + id + "/vote?userId=" + ownId).header("Cookie", attacker)
                .header("Content-Type", "application/json")
                .method("DELETE", HttpRequest.BodyPublishers.ofString("{\"userId\":" + ownId + "}"))), 200);
        assertThat(storedVotes(id)).isEqualTo(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"FOR'; DROP TABLE votes;--", "' OR '1'='1", "FOR') ON CONFLICT DO NOTHING;--",
            "'||(SELECT pg_sleep(5))||'", "$$; DELETE FROM votes;$$", ":userId"})
    void sqlPayloadsAreHarmless(String payload) throws Exception {
        long id = openProposal();
        bodyOf(vote(id, AGAINST), 200);
        long start = System.nanoTime();
        assertInvalid(vote(id, json.writeValueAsString(Map.of("choice", payload))));
        String encoded = URLEncoder.encode(payload.replace("/", ""), StandardCharsets.UTF_8).replace("+", "%20");
        for (String path : List.of("/proposals/" + encoded, "/proposals/" + id + encoded)) {
            assertInvalid(vote(cookie, path + "/vote", FOR));
            assertInvalid(cancelVote(cookie, path + "/vote"));
            assertInvalid(get(path + "/stream"));
        }
        assertRejected(vote("session_token=" + encoded, "/proposals/" + id + "/vote", FOR), 401, 8);
        assertThat((System.nanoTime() - start) / 1_000_000).as("milliseconds").isLessThan(4500); // No pg_sleep(5) ran
        assertMyVote(proposalWithId(id).get("myVote"), "AGAINST");
    }

    @ParameterizedTest
    @ValueSource(strings = {"SIMULATION", "DEMO_FOUR"})
    void otherScopesAreCompletelySeparate(String scope) throws Exception {
        long id = openProposal();
        int eligible = eligible();
        String outsider = cookieOfMemberIn(scope);
        long hidden = insert("SAFETY", scope, NOW.minusSeconds(60), CLOSES);

        assertTally(proposalWithId(id).get("tally"), 0, 0, eligible, false); // The outsider is not eligible
        for (String member : List.of(cookie, outsider)) {
            assertRejected(vote(member, "/proposals/" + hidden + "/vote", FOR), 404, 9);
            assertRejected(cancelVote(member, "/proposals/" + hidden + "/vote"), 404, 9);
            assertRejected(stream(member, "/proposals/" + hidden), 404, 9);
            assertRejected(send(request("/proposals/" + hidden).header("Cookie", member).GET()), 404, 9);
        }
        // An outsider cannot take part in the community's vote either.
        assertRejected(vote(outsider, "/proposals/" + id + "/vote", FOR), 404, 9);
        assertRejected(cancelVote(outsider, "/proposals/" + id + "/vote"), 404, 9);
        assertThat(storedVotes(id) + storedVotes(hidden)).isZero();

        // Even a vote written directly to the database is not counted, open or frozen.
        jdbc.update("""
                INSERT INTO votes (proposal_id, user_id, choice)
                SELECT ?, id, 'FOR' FROM users WHERE scope = ? AND email LIKE ?""", id, scope, "%" + TEST_DOMAIN);
        assertTally(proposalWithId(id).get("tally"), 0, 0, eligible, false);
        setClock(CLOSES);
        assertTally(proposalWithId(id).get("tally"), 0, 0, eligible, true);
        get("/proposals");
        assertThat(storedSnapshots(hidden)).isZero();
    }

    @Test
    void responsesAndLogsNeverTellWhoVoted(CapturedOutput output) throws Exception {
        long id = openProposal();
        String voter = cookie;
        String voterEmail = email;
        long voterId = userIn(me(voter)).get("id").asLong();
        HttpResponse<String> own = vote(id, FOR);
        cookie = registeredCookie(newEmail());
        HttpResponse<String> cancelled = cancelVote(id);
        for (HttpResponse<String> response : List.of(own, cancelled, get("/proposals"), get("/proposals/" + id))) {
            assertThat(response.statusCode()).isEqualTo(200);
            // The path of the caller's own vote names the people on it, and here that is only the caller.
            long callerId = response == own ? voterId : userIn(me(cookie)).get("id").asLong();
            JsonNode body = json.readTree(response.body());
            for (JsonNode path : body.findValues("path")) {
                assertThat(path.findValues("userId")).allMatch(userId -> userId.asLong() == callerId);
            }
            body.findParents("path").forEach(myVote -> ((ObjectNode) myVote).remove("path"));
            assertThat(body.toString()).doesNotContain(voterEmail).doesNotContain(TEST_DOMAIN)
                    .doesNotContainIgnoringCase("userId").doesNotContainIgnoringCase("voterId")
                    .doesNotContainIgnoringCase("voters\":[").doesNotContainIgnoringCase("email")
                    .doesNotContainIgnoringCase("scope").doesNotContainIgnoringCase("finalizedAt");
            assertThat(response.headers().firstValue("Cache-Control")).contains("no-store");
        }
        assertMyVote(proposalWithId(id).get("myVote"), null); // Another member's vote is not shown as mine
        assertThat(bodyOf(own, 200).get("myVote").get("choice").asText()).isEqualTo("FOR");
        assertThat(output).doesNotContain(voterEmail).doesNotContain("FOR\"").doesNotContain("user " + voterId);
    }

    /** The rule of stage 2 is still true: the voting paths do not open a way to change the proposal itself. */
    @ParameterizedTest
    @ValueSource(strings = {"PUT", "PATCH", "DELETE"})
    void aProposalWithVotesStillCannotBeChanged(String method) throws Exception {
        long id = openProposal();
        bodyOf(vote(id, FOR), 200);
        Map<String, Object> before = jdbc.queryForMap("SELECT * FROM proposals WHERE id = ?", id);
        for (String path : List.of("/proposals", "/proposals/" + id)) {
            assertRejected(send(request(path).header("Cookie", cookie).header("Content-Type", "application/json")
                    .method(method, HttpRequest.BodyPublishers.ofString("{\"title\":\"כותרת אחרת\",\"choice\":\"FOR\"}"))), 405, 3);
        }
        assertThat(jdbc.queryForMap("SELECT * FROM proposals WHERE id = ?", id)).isEqualTo(before);
    }

    @Test
    void foreignWebsitesCannotVoteOrWatch() throws Exception {
        long id = openProposal();
        for (var foreign : List.of(voteRequest(cookie, "/proposals/" + id + "/vote", FOR),
                request("/proposals/" + id + "/vote").header("Cookie", cookie).DELETE(),
                request("/proposals/" + id + "/stream").header("Cookie", cookie).GET())) {
            assertThat(send(foreign.header("Origin", "https://evil.example")).statusCode()).isEqualTo(403);
        }
        assertThat(storedVotes(id)).isZero();
        for (String method : List.of("PUT", "DELETE")) {
            HttpResponse<String> preflight = send(request("/proposals/" + id + "/vote").header("Origin", ORIGIN)
                    .header("Access-Control-Request-Method", method)
                    .header("Access-Control-Request-Headers", "content-type")
                    .method("OPTIONS", HttpRequest.BodyPublishers.noBody()));
            assertThat(preflight.statusCode()).isEqualTo(200);
            assertThat(preflight.headers().firstValue("Access-Control-Allow-Origin")).contains(ORIGIN);
            assertThat(preflight.headers().firstValue("Access-Control-Allow-Credentials")).contains("true");
        }
    }

    /** The header a browser's EventSource sends. Errors must still be JSON. */
    private HttpResponse<String> stream(String cookie, String proposalPath) throws Exception {
        return send(request(proposalPath + "/stream").header("Cookie", cookie).header("Accept", "text/event-stream").GET());
    }
}
