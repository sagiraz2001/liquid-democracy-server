package com.college.security;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockReset;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.junit.jupiter.api.BeforeEach;

import java.time.Clock;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

/** The server's clock is controlled by the test, so a minute passes at once. */
@TestPropertySource(properties = "auth.rate-limit.login-per-minute=60")
class CooldownRecoveryTest extends SecurityTestBase {

    private static final Instant START = Instant.parse("2027-01-01T10:00:00Z");

    /** Not reset after a test: scheduled jobs of a server that waits for its next test still need the time. */
    @MockitoBean(reset = MockReset.NONE)
    private Clock clock;

    @BeforeEach
    void startClock() {
        when(clock.instant()).thenReturn(START);
    }

    @Test
    @DisplayName("BE-12: login works again after the cooldown, and success resets the counter")
    void loginRecoversAfterTheCooldown() throws Exception {
        String email = newEmail();
        String firstCookie = registeredCookie(email);
        fail(email, 5);
        assertRejected(login(email, PASSWORD), 429, 7);

        when(clock.instant()).thenReturn(START.plusSeconds(59));
        assertRejected(login(email, PASSWORD), 429, 7);

        when(clock.instant()).thenReturn(START.plusSeconds(60));
        String cookie = cookieOf(login(email, PASSWORD));
        assertThat(cookie).isNotEqualTo(firstCookie);
        assertThat(me(cookie).statusCode()).isEqualTo(200);

        // The counter starts from zero: 4 more failures do not block.
        fail(email, 4);
        assertThat(login(email, PASSWORD).statusCode()).isEqualTo(200);
    }

    @Test
    @DisplayName("BE-13: 70 logins with different emails in a minute: 60 are processed, 10 are refused")
    void passwordSprayingAtTheDefaultLimit() throws Exception {
        when(clock.instant()).thenReturn(START.plusSeconds(3600)); // A new window
        for (int i = 1; i <= 70; i++) {
            boolean allowed = i <= 60;
            assertRejected(login(newEmail(), "Wrong!2026"), allowed ? 401 : 429, allowed ? 5 : 7);
        }
        when(clock.instant()).thenReturn(START.plusSeconds(3660));
        assertRejected(login(newEmail(), "Wrong!2026"), 401, 5);
    }

    private void fail(String email, int times) throws Exception {
        for (int i = 0; i < times; i++) {
            assertRejected(login(email, "Wrong!2026"), 401, 5);
        }
    }
}
