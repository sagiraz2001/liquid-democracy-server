package com.college.security;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.TestPropertySource;

import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** Limits per IP address, on top of the cooldown per email and IP. Small numbers keep the test short. */
@TestPropertySource(properties = {"auth.rate-limit.login-per-minute=8", "auth.rate-limit.register-per-minute=3",
        "proposals.rate-limit.user-per-minute=3"})
class RateLimitTest extends SecurityTestBase {

    @Test
    void passwordSprayingOverManyEmailsIsLimitedEvenWithForgedAddresses() throws Exception {
        for (int i = 0; i < 8; i++) {
            assertRejected(login(newEmail(), "Wrong!2026"), 401, 5);
        }
        assertRejected(login(newEmail(), "Wrong!2026"), 429, 7);
        assertRejected(send(request("/auth/login").header("X-Forwarded-For", "203.0.113.9")
                .header("Forwarded", "for=203.0.113.9").header(HttpHeaders.CONTENT_TYPE, "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(
                        json.writeValueAsString(registration(newEmail(), "Wrong!2026"))))), 429, 7);
    }

    @Test
    void massRegistrationIsLimited() throws Exception {
        for (int i = 0; i < 3; i++) {
            assertRejected(register(newEmail(), "weak"), 400, 3, true); // Invalid input does not use the quota
            assertThat(register(newEmail(), PASSWORD).statusCode()).isEqualTo(200);
        }
        String email = newEmail();
        assertRejected(register(email, PASSWORD), 429, 7);
        assertThat(userCount(email)).isZero();
    }

    @Test
    void proposalSpamIsLimitedAndNotStored() throws Exception {
        // Logs in instead of registering, because the registration test uses that quota.
        String email = newEmail();
        jdbc.update("INSERT INTO users (email, password_hash, full_name) VALUES (?, 'x', 'Dana')", email);
        long userId = jdbc.queryForObject("SELECT id FROM users WHERE email = ?", Long.class, email);
        jdbc.update("""
                INSERT INTO tokens (token_hash, user_id, expires_at)
                VALUES (encode(sha256(?::bytea), 'hex'), ?, NOW() + INTERVAL '1 hour')""", email, userId);
        String cookie = "session_token=" + email;

        for (int i = 0; i < 3; i++) {
            assertThat(publish(cookie, "x").statusCode()).isEqualTo(400); // Invalid input does not use the quota
            assertThat(publish(cookie, "הצעה תקינה").statusCode()).isEqualTo(201);
        }
        assertRejected(publish(cookie, "הצעה תקינה"), 429, 7);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM proposals WHERE created_by = ?", Integer.class, userId))
                .isEqualTo(3);
        assertThat(send(request("/proposals").header("Cookie", cookie).GET()).statusCode()).isEqualTo(200);
    }

    private HttpResponse<String> publish(String cookie, String title) throws Exception {
        String body = json.writeValueAsString(Map.of("title", title, "description", "תיאור ארוך מספיק",
                "topic", "SAFETY", "openNow", true, "closesAt", Instant.now().plusSeconds(3600).toString()));
        return send(request("/proposals").header("Cookie", cookie).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body)));
    }

    private static void assertRejected(HttpResponse<String> response, int status, int code, boolean hasMessage) {
        assertThat(response.statusCode()).isEqualTo(status);
        assertThat(response.body()).contains("\"errorCode\":" + code);
        assertThat(response.body().contains("message")).isEqualTo(hasMessage);
    }
}
