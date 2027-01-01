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
    private final IpRateLimiter limiter = new IpRateLimiter(clock, 2, 1, 2, 3, 2, 3, 2, 3);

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
    void addressesOfOneIpv6NetworkShareALimit() {
        when(clock.instant()).thenReturn(START);
        assertThat(limiter.allowRegistration("2001:db8:1:2::1")).isTrue();
        assertThat(limiter.allowRegistration("2001:db8:1:2:ffff:ffff:ffff:ffff")).isFalse();
        assertThat(limiter.allowRegistration("2001:db8:1:3::1")).isTrue();
    }

    @Test
    void proposalsAreLimitedPerUserAndPerAddress() {
        when(clock.instant()).thenReturn(START);
        assertThat(limiter.allowProposal(1, IP)).isTrue();
        assertThat(limiter.allowProposal(1, IP)).isTrue();
        assertThat(limiter.allowProposal(1, IP)).isFalse();
        assertThat(limiter.allowProposal(1, "10.0.0.2")).isFalse(); // Changing the address does not help the user
        assertThat(limiter.allowProposal(2, IP)).isTrue(); // User 1's refused requests did not use the shared quota
        assertThat(limiter.allowProposal(3, IP)).isFalse(); // Many accounts at one address are limited too
        assertThat(limiter.allowProposal(3, "10.0.0.2")).isTrue();
    }

    @Test
    void votesAreLimitedPerSessionUserAndAddress() {
        when(clock.instant()).thenReturn(START);
        assertThat(limiter.allowVoteRequest("session1", IP)).isTrue();
        assertThat(limiter.allowVoteRequest("session1", IP)).isTrue();
        assertThat(limiter.allowVoteRequest("session1", IP)).isFalse();
        assertThat(limiter.allowVoteRequest("session2", IP)).isTrue(); // The refused request did not use shared quota
        int keys = limiter.trackedKeys();
        for (int i = 0; i < 100; i++) {
            assertThat(limiter.allowVoteRequest("forged" + i, IP)).isFalse();
        }
        assertThat(limiter.trackedKeys()).isEqualTo(keys); // Forged sessions cannot fill the memory
        assertThat(limiter.allowVoteRequest("session2", "10.0.0.2")).isTrue();

        assertThat(limiter.allowVote(1)).isTrue();
        assertThat(limiter.allowVote(1)).isTrue();
        assertThat(limiter.allowVote(1)).isFalse();
        assertThat(limiter.allowVote(2)).isTrue();
        when(clock.instant()).thenReturn(START.plusSeconds(60));
        assertThat(limiter.allowVote(1)).isTrue();
        assertThat(limiter.allowVoteRequest("session1", IP)).isTrue();
    }

    @Test
    void delegationsHaveTheirOwnLimits() {
        when(clock.instant()).thenReturn(START);
        assertThat(limiter.allowVoteRequest("session1", IP)).isTrue();
        assertThat(limiter.allowDelegationRequest("session1", IP)).isTrue();
        assertThat(limiter.allowDelegationRequest("session1", IP)).isTrue();
        assertThat(limiter.allowDelegationRequest("session1", IP)).isFalse();
        assertThat(limiter.allowDelegationRequest("session2", IP)).isTrue();
        assertThat(limiter.allowDelegationRequest("session3", IP)).isFalse();
        assertThat(limiter.allowVoteRequest("session1", IP)).isTrue();

        assertThat(limiter.allowDelegation(1)).isTrue();
        assertThat(limiter.allowDelegation(1)).isTrue();
        assertThat(limiter.allowDelegation(1)).isFalse();
        assertThat(limiter.allowVote(1)).isTrue();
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
