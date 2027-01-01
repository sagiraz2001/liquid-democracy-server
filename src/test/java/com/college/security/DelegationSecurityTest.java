package com.college.security;

import com.fasterxml.jackson.databind.JsonNode;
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
class DelegationSecurityTest extends DelegationTestBase {

    @Test
    void everyEndpointNeedsAValidSession() throws Exception {
        Member target = member("דנה");
        Member expired = member("פג תוקף");
        jdbc.update("""
                UPDATE tokens SET expires_at = NOW() - INTERVAL '1 second'
                WHERE token_hash = encode(sha256(?::bytea), 'hex')""", expired.cookie().substring("session_token=".length()));
        Member revoked = member("התנתק");
        logout(revoked.cookie());
        for (String attacker : List.of("other=1", "session_token=", "session_token=forged", "session_token=%u0041",
                target.cookie() + "x", expired.cookie(), revoked.cookie())) {
            for (String path : List.of("/delegations/me", "/delegations/candidates", "/delegations/stream")) {
                assertRejected(send(request(path).header("Cookie", attacker).GET()), 401, 8);
            }
            assertRejected(putDelegate(attacker, "{\"delegateId\":" + target.id() + "}"), 401, 8);
            assertRejected(putDelegate(attacker, "{}"), 401, 8); // Nothing about the input before the session
            assertRejected(send(request("/delegations/me").header("Cookie", attacker).DELETE()), 401, 8);
        }
        assertRejected(send(request("/delegations/me").GET()), 401, 8);
        assertRejected(send(request("/delegations/me").header("Authorization", "Bearer " + target.cookie()).GET()), 401, 8);
        assertThat(storedDelegate(expired)).isNull();
    }

    @Test
    void theDelegatorIsAlwaysTheLoggedInMember() throws Exception {
        Member attacker = member("תוקף");
        Member victim = member("קורבן");
        Member target = member("יעד");
        String body = json.writeValueAsString(Map.of("delegateId", target.id(), "delegatorId", victim.id(), "userId", victim.id(),
                "id", victim.id(), "email", victim.email(), "scope", "SIMULATION"));
        JsonNode state = bodyOf(send(request("/delegations/me?userId=" + victim.id() + "&delegatorId=" + victim.id())
                .header("Cookie", attacker.cookie()).header("Content-Type", "application/json")
                .PUT(HttpRequest.BodyPublishers.ofString(body))), 200);
        assertThat(state.get("delegate").get("id").asLong()).isEqualTo(target.id());
        assertThat(storedDelegate(attacker)).isEqualTo(target.id());
        assertThat(storedDelegate(victim)).isNull();

        delegate(victim, target);
        bodyOf(send(request("/delegations/me?userId=" + victim.id()).header("Cookie", attacker.cookie())
                .header("Content-Type", "application/json")
                .method("DELETE", HttpRequest.BodyPublishers.ofString("{\"delegatorId\":" + victim.id() + "}"))), 200);
        assertThat(storedDelegate(attacker)).isNull();
        assertThat(storedDelegate(victim)).isEqualTo(target.id());
    }

    @Test
    void nobodyCanReadWhoDelegatedToSomeoneElse() throws Exception {
        Member noa = member("נועה");
        Member omer = member("עומר");
        Member stranger = member("זר");
        delegate(noa, omer);
        assertThat(delegations(omer).get("incoming").get("directDelegators").toString()).contains(noa.email());
        for (String path : List.of("/delegations/me?userId=" + omer.id(), "/delegations/me?delegateId=" + omer.id())) {
            JsonNode own = bodyOf(get(stranger, path), 200);
            assertThat(own.get("incoming").get("directCount").asInt()).isZero();
            assertThat(own.toString()).doesNotContain(noa.email()).doesNotContain(omer.email());
        }
        assertRejected(get(stranger, "/delegations/incoming?userId=" + omer.id()), 404, 9);
        assertThat(bodyOf(get(stranger, "/delegations/candidates"), 200).get("candidates"))
                .allMatch(c -> !c.get("wouldCreateCycle").asBoolean() && c.size() == 6);
    }

    /** Emails belong only to the candidates and the delegations page. A delegate's vote is shown, a skipped member's is not. */
    @Test
    void votesPathsAndLogsHoldNoEmails(CapturedOutput output) throws Exception {
        Member noa = member("נועה");
        Member omer = member("עומר");
        Member yael = member("יעל");
        long id = openProposal();
        delegate(omer, yael);
        delegate(noa, omer);
        HttpResponse<String> cycle = choose(yael, noa.id());
        voteAs(yael, id, FOR);
        HttpResponse<String> voted = vote(omer.cookie(), "/proposals/" + id + "/vote", AGAINST);
        JsonNode bypassed = proposalAs(noa, id).get("myVote").get("path").get(2);
        assertThat(bypassed.get("role").asText()).isEqualTo("BYPASSED");
        assertThat(bypassed.get("choice").isNull()).isTrue();
        for (HttpResponse<String> response : List.of(cycle, voted, get(noa, "/proposals"), get(noa, "/proposals/" + id))) {
            assertThat(response.body()).doesNotContain("@").doesNotContain("email");
            assertThat(response.headers().firstValue("Cache-Control")).contains("no-store");
        }
        setClock(CLOSES);
        proposalAs(noa, id);
        assertThat(jdbc.queryForList("SELECT path_json FROM proposal_vote_resolutions WHERE proposal_id = ?", String.class, id))
                .isNotEmpty().noneMatch(path -> path.contains("@"));
        assertThat(output).doesNotContain(TEST_DOMAIN).doesNotContain("ERROR").doesNotContain("Exception");
    }

    /** Somebody outside the chain learns only totals. */
    @Test
    void aStrangerSeesNothingAboutTheChain() throws Exception {
        Member noa = member("נועה");
        Member omer = member("עומר");
        Member stranger = member("זר");
        long id = openProposal();
        delegate(noa, omer);
        voteAs(omer, id, FOR);
        assertThat(describe(proposalAs(stranger, id).get("myVote"))).isEqualTo("NOT_COUNTED: זר YOU");
        assertThat(describe(proposalAs(omer, id).get("myVote"))).isEqualTo("VOTED_DIRECT FOR: עומר YOU FOR"); // Not who is behind
        assertThat(get(stranger, "/proposals/" + id).body()).doesNotContain("נועה").doesNotContain("עומר");
    }

    @ParameterizedTest
    @ValueSource(strings = {"'; DROP TABLE delegations;--", "' OR '1'='1", "%' OR scope='SIMULATION'--", "'||(SELECT pg_sleep(5))||'",
            "\\", ":scope", "$$; DELETE FROM delegations;$$"})
    void sqlPayloadsAreHarmless(String payload) throws Exception {
        Member noa = member("נועה");
        Member omer = member("עומר");
        delegate(noa, omer);
        long start = System.nanoTime();
        String encoded = URLEncoder.encode(payload, StandardCharsets.UTF_8);
        for (String parameter : List.of("q", "department")) {
            assertThat(bodyOf(get(noa, "/delegations/candidates?" + parameter + "=" + encoded), 200).get("candidates")).isEmpty();
        }
        assertInvalid(putDelegate(noa.cookie(), json.writeValueAsString(Map.of("delegateId", payload))));
        assertThat((System.nanoTime() - start) / 1_000_000).as("milliseconds").isLessThan(4500);
        assertThat(storedDelegate(noa)).isEqualTo(omer.id());
    }

    @Test
    void foreignWebsitesCannotChangeDelegations() throws Exception {
        Member noa = member("נועה");
        Member omer = member("עומר");
        for (var foreign : List.of(delegateRequest(noa.cookie(), "{\"delegateId\":" + omer.id() + "}"),
                request("/delegations/me").header("Cookie", noa.cookie()).DELETE(),
                request("/delegations/stream").header("Cookie", noa.cookie()).GET())) {
            assertThat(send(foreign.header("Origin", "https://evil.example")).statusCode()).isEqualTo(403);
        }
        assertThat(storedDelegate(noa)).isNull();
    }
}
