package com.college.services;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class IpRateLimiterTest {

    private static final Instant START = Instant.parse("2027-01-01T10:00:00Z");
    private static final String IP = "10.0.0.1";

    private final Clock clock = mock(Clock.class);
    private final IpRateLimiter limiter = new IpRateLimiter(clock, 2, 1);

    @Test
    void limitIsPerAddressAndPerActionAndEndsAfterAMinute() {
        when(clock.instant()).thenReturn(START);
        assertThat(limiter.allowLogin(IP)).isTrue();
        assertThat(limiter.allowLogin(IP)).isTrue();
        assertThat(limiter.allowLogin(IP)).isFalse();
        assertThat(limiter.allowLogin("10.0.0.2")).isTrue();
        assertThat(limiter.allowRegistration(IP)).isTrue();
        assertThat(limiter.allowRegistration(IP)).isFalse();

        when(clock.instant()).thenReturn(START.plusSeconds(59));
        assertThat(limiter.allowLogin(IP)).isFalse();
        when(clock.instant()).thenReturn(START.plusSeconds(60));
        assertThat(limiter.allowLogin(IP)).isTrue();
    }

    @Test
    void oldWindowsAreForgotten() {
        when(clock.instant()).thenReturn(START);
        limiter.allowLogin(IP);
        limiter.removeOldWindows();
        assertThat(limiter.trackedKeys()).isEqualTo(1);
        when(clock.instant()).thenReturn(START.plusSeconds(60));
        limiter.removeOldWindows();
        assertThat(limiter.trackedKeys()).isZero();
    }
}
