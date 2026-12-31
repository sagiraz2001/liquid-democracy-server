package com.college.services;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;

class LoginAttemptServiceTest {

    private static final String EMAIL = "dana@airflow.co.il";
    private static final String IP = "10.0.0.1";

    private final MutableClock clock = new MutableClock();
    private final LoginAttemptService service = new LoginAttemptService(clock);

    @Test
    void fourFailuresDoNotBlock() {
        fail(4);
        assertThat(service.isBlocked(EMAIL, IP)).isFalse();
    }

    @Test
    void fifthFailureBlocksForSixtySeconds() {
        fail(5);
        assertThat(service.isBlocked(EMAIL, IP)).isTrue();
        clock.advance(Duration.ofSeconds(59));
        assertThat(service.isBlocked(EMAIL, IP)).isTrue();
        clock.advance(Duration.ofSeconds(1));
        assertThat(service.isBlocked(EMAIL, IP)).isFalse();
    }

    @Test
    void fifthAttemptMayStartButTheSixthMayNot() {
        fail(4);
        assertThat(service.tryStartAttempt(EMAIL, IP)).isTrue();
        assertThat(service.tryStartAttempt(EMAIL, IP)).isFalse();
    }

    @Test
    void failuresOlderThanFiveMinutesDoNotCount() {
        fail(4);
        clock.advance(Duration.ofMinutes(5).plusSeconds(1));
        fail(1);
        assertThat(service.isBlocked(EMAIL, IP)).isFalse();
    }

    @Test
    void successResetsTheCounter() {
        fail(4);
        service.recordSuccess(EMAIL, IP);
        fail(4);
        assertThat(service.isBlocked(EMAIL, IP)).isFalse();
    }

    @Test
    void sharedIpDoesNotBlockAnotherAccount() {
        fail(5);
        assertThat(service.isBlocked("other@airflow.co.il", IP)).isFalse();
        assertThat(service.isBlocked(EMAIL, "10.0.0.2")).isFalse();
    }

    @Test
    void changingTheAddressInsideOneIpv6NetworkDoesNotAvoidTheCooldown() {
        for (int i = 1; i <= 5; i++) {
            assertThat(service.tryStartAttempt(EMAIL, "2001:db8:1:2::" + i)).isTrue();
        }
        assertThat(service.isBlocked(EMAIL, "2001:db8:1:2::6")).isTrue();
        assertThat(service.isBlocked(EMAIL, "2001:db8:1:3::6")).isFalse();
    }

    @Test
    void cleanupDropsStaleEntriesButKeepsActiveCooldown() {
        service.tryStartAttempt("stale@airflow.co.il", IP);
        clock.advance(Duration.ofMinutes(6));
        fail(5);
        service.removeStaleEntries();
        assertThat(service.trackedKeys()).isEqualTo(1);
        assertThat(service.isBlocked(EMAIL, IP)).isTrue();
    }

    private void fail(int times) {
        for (int i = 0; i < times; i++) {
            service.tryStartAttempt(EMAIL, IP);
        }
    }

    private static class MutableClock extends Clock {
        private Instant now = Instant.parse("2027-01-01T10:00:00Z");

        void advance(Duration duration) {
            now = now.plus(duration);
        }

        @Override
        public Instant instant() {
            return now;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }
    }
}
