package com.college.security;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.test.context.bean.override.mockito.MockReset;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

/**
 * Real HTTP with a server clock controlled by the test. The table may already hold other proposals (demo data),
 * so tests look only at their own IDs and compare counts before and after.
 */
abstract class ProposalTestBase extends SecurityTestBase {

    static final Instant NOW = Instant.parse("2027-01-01T10:00:00Z");
    static final String TITLE = "הארכת המנוחה בין טיסות";
    static final String DESCRIPTION = "הצעה להאריך את זמן המנוחה בין טיסות לילה.";

    /** Not reset after a test: scheduled jobs of a server that waits for its next test still need the time. */
    @MockitoBean(reset = MockReset.NONE)
    Clock clock;

    String email;
    String cookie;

    @BeforeEach
    void startClockAndRegister() throws Exception {
        setClock(NOW);
        email = newEmail();
        cookie = registeredCookie(email);
    }

    void setClock(Instant instant) {
        when(clock.instant()).thenReturn(instant);
    }

    /** A valid request: opens in an hour, closes in two. */
    static Map<String, Object> proposal() {
        Map<String, Object> body = new HashMap<>();
        body.put("title", TITLE);
        body.put("description", DESCRIPTION);
        body.put("topic", "SAFETY");
        body.put("openNow", false);
        body.put("opensAt", NOW.plusSeconds(3600).toString());
        body.put("closesAt", NOW.plusSeconds(7200).toString());
        return body;
    }

    static Map<String, Object> proposalWith(String field, Object value) {
        Map<String, Object> body = proposal();
        body.put(field, value);
        return body;
    }

    HttpResponse<String> publish(Object body) throws Exception {
        return publishRaw(json.writeValueAsString(body));
    }

    HttpResponse<String> publishRaw(String body) throws Exception {
        return send(request("/proposals").header("Cookie", cookie).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body)));
    }

    HttpResponse<String> get(String path) throws Exception {
        return send(request(path).header("Cookie", cookie).GET());
    }

    JsonNode published(Object body) throws Exception {
        return bodyOf(publish(body), 201).get("proposal");
    }

    JsonNode bodyOf(HttpResponse<String> response, int status) throws Exception {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(status);
        return json.readTree(response.body());
    }

    /** Stores a proposal directly, for states and scopes that the API cannot create. */
    long insert(String topic, String scope, Instant opensAt, Instant closesAt) {
        return jdbc.queryForObject("""
                INSERT INTO proposals (title, description, topic, created_by, opens_at, closes_at, scope)
                VALUES (?, ?, ?, (SELECT id FROM users WHERE email = ?), ?, ?, ?) RETURNING id""", Long.class,
                TITLE, DESCRIPTION, topic, email, Timestamp.from(opensAt), Timestamp.from(closesAt), scope);
    }

    /** IDs in the order returned, without proposals that this test did not create. */
    List<Long> listedIds(String query, List<Long> own) throws Exception {
        List<Long> ids = new ArrayList<>();
        bodyOf(get("/proposals" + query), 200).get("proposals").forEach(p -> ids.add(p.get("id").asLong()));
        ids.retainAll(own);
        return ids;
    }

    int ownProposals() {
        return jdbc.queryForObject("""
                SELECT COUNT(*) FROM proposals WHERE created_by = (SELECT id FROM users WHERE email = ?)""",
                Integer.class, email);
    }

    /** The one form of every 400: these three fields, and a message in Hebrew only, so no exception text can hide. */
    static void assertInvalid(HttpResponse<String> response) {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(400);
        assertThat(response.headers().firstValue("Content-Type").orElse("")).startsWith("application/json");
        assertThat(response.body())
                .matches("\\{\"success\":false,\"errorCode\":3,\"message\":\"[\u05d0-\u05ea][\u05d0-\u05ea0-9 ,.-]+\\.\"}");
    }
}
