package com.college.security;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.TestPropertySource;

import java.net.http.HttpRequest;

import static org.assertj.core.api.Assertions.assertThat;

/** Limits per IP address, on top of the cooldown per email and IP. Small numbers keep the test short. */
@TestPropertySource(properties = {"auth.rate-limit.login-per-minute=8", "auth.rate-limit.register-per-minute=3"})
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

    private static void assertRejected(java.net.http.HttpResponse<String> response, int status, int code, boolean hasMessage) {
        assertThat(response.statusCode()).isEqualTo(status);
        assertThat(response.body()).contains("\"errorCode\":" + code);
        assertThat(response.body().contains("message")).isEqualTo(hasMessage);
    }
}
