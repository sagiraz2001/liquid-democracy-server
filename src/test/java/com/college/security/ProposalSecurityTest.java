package com.college.security;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.junit.jupiter.api.extension.ExtendWith;

import java.net.URLEncoder;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

@ExtendWith(OutputCaptureExtension.class)
class ProposalSecurityTest extends ProposalTestBase {

    @Test
    void everyEndpointNeedsAValidSession() throws Exception {
        String id = published(proposal()).get("id").asText();
        String valid = cookie;
        String expired = registeredCookie(newEmail());
        jdbc.update("""
                UPDATE tokens SET expires_at = NOW() - INTERVAL '1 second'
                WHERE token_hash = encode(sha256(?::bytea), 'hex')""", expired.substring("session_token=".length()));
        String revoked = registeredCookie(newEmail());
        logout(revoked);

        for (String attacker : List.of("other=1", "session_token=", "session_token=forged", "session_token=%u0041",
                valid + "x", expired, revoked)) {
            cookie = attacker;
            assertRejected(get("/proposals"), 401, 8);
            assertRejected(get("/proposals/" + id), 401, 8);
            assertRejected(publish(proposal()), 401, 8);
            // Nothing about the input is revealed before the session is checked.
            assertRejected(get("/proposals/abc"), 401, 8);
            assertRejected(get("/proposals?status=x&topic=y"), 401, 8);
            assertRejected(publish(Map.of()), 401, 8);
        }
        assertRejected(send(request("/proposals").GET()), 401, 8);
        assertRejected(send(request("/proposals/" + id).GET()), 401, 8);
        assertRejected(postJson("/proposals", proposal()), 401, 8);
        assertRejected(send(request("/proposals").header("Authorization", "Bearer " + valid).GET()), 401, 8);
        cookie = valid;
        assertThat(ownProposals()).isEqualTo(1);
    }

    @Test
    void privilegedFieldsInTheBodyAreIgnored() throws Exception {
        String other = newEmail();
        long otherId = userIn(register(other, PASSWORD)).get("id").asLong();
        Map<String, Object> body = proposal();
        body.putAll(Map.of("id", 1, "createdBy", otherId, "created_by", otherId, "userId", otherId,
                "createdByName", "מנהל", "scope", "SIMULATION", "status", "CLOSED", "isMine", false));
        body.put("createdAt", "2000-01-01T00:00:00Z");
        JsonNode proposal = published(body);
        assertThat(proposal.get("status").asText()).isEqualTo("SCHEDULED");
        assertThat(proposal.get("isMine").asBoolean()).isTrue();
        assertThat(proposal.get("createdByName").asText()).isEqualTo("דנה לוי");
        assertThat(proposal.get("createdAt").asText()).isEqualTo(NOW.toString());

        Map<String, Object> row = jdbc.queryForMap("SELECT * FROM proposals WHERE id = ?", proposal.get("id").asLong());
        long ownId = userIn(me(cookie)).get("id").asLong();
        assertThat(row).containsEntry("scope", "COMMUNITY").containsEntry("created_by", ownId);
        assertThat(row).doesNotContainKey("status"); // The status is computed, never stored
    }

    @ParameterizedTest
    @ValueSource(strings = {"' OR '1'='1", "'; DROP TABLE proposals;--", "x'); DELETE FROM users;--",
            "' UNION SELECT id, email, password_hash FROM users--", "'||(SELECT pg_sleep(5))||'",
            "' AND 1=CAST((SELECT version()) AS int)--", "$$; DROP TABLE proposals;$$", "\\'; SELECT 1;--",
            ":now OR 1=1 ? {ts}"})
    void sqlPayloadsAreOnlyText(String payload) throws Exception {
        long start = System.nanoTime();
        Map<String, Object> body = proposalWith("title", payload);
        body.put("description", payload + payload);
        JsonNode proposal = published(body);
        assertThat(proposal.get("title").asText()).isEqualTo(payload);
        assertThat(jdbc.queryForMap("SELECT title, description FROM proposals WHERE id = ?", proposal.get("id").asLong()))
                .containsEntry("title", payload).containsEntry("description", payload + payload);

        String encoded = URLEncoder.encode(payload, StandardCharsets.UTF_8).replace("+", "%20");
        assertInvalid(publish(proposalWith("topic", payload)));
        assertInvalid(publish(proposalWith("closesAt", payload)));
        assertInvalid(get("/proposals?topic=" + encoded));
        assertInvalid(get("/proposals?status=" + encoded));
        assertInvalid(get("/proposals?topic=SAFETY" + encoded));
        assertInvalid(get("/proposals/1" + encoded));

        assertThat((System.nanoTime() - start) / 1_000_000).as("milliseconds").isLessThan(4500); // No pg_sleep(5) ran
        assertThat(get("/proposals/" + proposal.get("id")).statusCode()).isEqualTo(200);
    }

    @ParameterizedTest
    @CsvSource({"PUT", "PATCH", "DELETE"})
    void aPublishedProposalCannotBeChangedOrDeletedEvenByItsCreator(String method) throws Exception {
        long id = published(proposal()).get("id").asLong();
        Map<String, Object> before = jdbc.queryForMap("SELECT * FROM proposals WHERE id = ?", id);
        for (String path : List.of("/proposals", "/proposals/" + id)) {
            assertRejected(send(request(path).header("Cookie", cookie).header("Content-Type", "application/json")
                    .method(method, HttpRequest.BodyPublishers.ofString("{\"closesAt\":\"2027-01-01T10:00:00Z\"}"))), 405, 3);
        }
        assertRejected(send(request("/proposals/" + id).header("Cookie", cookie)
                .header("Content-Type", "application/json").header("X-HTTP-Method-Override", method)
                .POST(HttpRequest.BodyPublishers.ofString("{\"_method\":\"" + method + "\"}"))), 405, 3);
        for (String action : List.of("close", "edit", "delete")) {
            assertRejected(send(request("/proposals/" + id + "/" + action).header("Cookie", cookie)
                    .POST(HttpRequest.BodyPublishers.noBody())), 404, 9);
        }
        assertThat(jdbc.queryForMap("SELECT * FROM proposals WHERE id = ?", id)).isEqualTo(before);
    }

    @Test
    void responsesAndLogsNeverContainTheCreatorsPrivateData(CapturedOutput output) throws Exception {
        HttpResponse<String> created = publish(proposal());
        String id = bodyOf(created, 201).get("proposal").get("id").asText();
        cookie = registeredCookie(newEmail());
        for (HttpResponse<String> response : List.of(created, get("/proposals"), get("/proposals/" + id))) {
            assertThat(response.body()).doesNotContain(email).doesNotContain(TEST_DOMAIN)
                    .doesNotContainIgnoringCase("email").doesNotContainIgnoringCase("password")
                    .doesNotContainIgnoringCase("token").doesNotContainIgnoringCase("scope");
            assertThat(response.headers().firstValue("Cache-Control")).contains("no-store");
            assertThat(response.headers().firstValue("Set-Cookie")).isEmpty();
        }
        assertThat(output).doesNotContain(email).doesNotContain(TITLE);
    }

    @Test
    void markupIsReturnedOnlyAsJsonText() throws Exception {
        String markup = "<script>alert(1)</script>";
        Map<String, Object> body = proposalWith("title", markup);
        body.put("description", markup);
        HttpResponse<String> response = publish(body);
        JsonNode proposal = bodyOf(response, 201).get("proposal");
        assertThat(proposal.get("title").asText()).isEqualTo(markup);
        assertThat(proposal.get("description").asText()).isEqualTo(markup);
        assertThat(jdbc.queryForMap("SELECT title, description FROM proposals WHERE id = ?", proposal.get("id").asLong()))
                .containsEntry("title", markup).containsEntry("description", markup);
        assertThat(response.headers().firstValue("Content-Type").orElseThrow()).startsWith("application/json");
        assertThat(response.headers().firstValue("X-Content-Type-Options")).contains("nosniff");
    }

    @Test
    void foreignWebsitesAndFormsCannotPublish() throws Exception {
        String body = json.writeValueAsString(proposal());
        assertThat(send(request("/proposals").header("Cookie", cookie).header("Origin", "https://evil.example")
                .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(body)))
                .statusCode()).isEqualTo(403);
        assertRejected(send(request("/proposals").header("Cookie", cookie).header("Content-Type", "text/plain")
                .POST(HttpRequest.BodyPublishers.ofString(body))), 415, 3);
        assertRejected(publishRaw(" ".repeat(17 * 1024) + body), 413, 3);
        assertThat(ownProposals()).isZero();
    }
}
