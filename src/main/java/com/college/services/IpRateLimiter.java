package com.college.services;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Limits requests in windows of one minute. The limit per IP address is loose, because a whole office can share
 * one address. It stops mass registration and trying one password on many emails, which the cooldown
 * per email (LoginAttemptService) does not see. Publishing, voting and delegating also have a
 * stricter limit per user.
 */
@Service
public class IpRateLimiter {

    private static final Duration WINDOW = Duration.ofMinutes(1);

    private final ConcurrentHashMap<String, Window> windowsByKey = new ConcurrentHashMap<>();
    private final Clock clock;
    private final int loginsPerMinute;
    private final int registrationsPerMinute;
    private final int proposalsPerUser;
    private final int proposalsPerIp;
    private final int votesPerUser;
    private final int votesPerIp;
    private final int delegationsPerUser;
    private final int delegationsPerIp;

    public IpRateLimiter(Clock clock,
                         @Value("${auth.rate-limit.login-per-minute}") int loginsPerMinute,
                         @Value("${auth.rate-limit.register-per-minute}") int registrationsPerMinute,
                         @Value("${proposals.rate-limit.user-per-minute}") int proposalsPerUser,
                         @Value("${proposals.rate-limit.ip-per-minute}") int proposalsPerIp,
                         @Value("${votes.rate-limit.user-per-minute}") int votesPerUser,
                         @Value("${votes.rate-limit.ip-per-minute}") int votesPerIp,
                         @Value("${delegations.rate-limit.user-per-minute}") int delegationsPerUser,
                         @Value("${delegations.rate-limit.ip-per-minute}") int delegationsPerIp) {
        this.clock = clock;
        this.loginsPerMinute = loginsPerMinute;
        this.registrationsPerMinute = registrationsPerMinute;
        this.proposalsPerUser = proposalsPerUser;
        this.proposalsPerIp = proposalsPerIp;
        this.votesPerUser = votesPerUser;
        this.votesPerIp = votesPerIp;
        this.delegationsPerUser = delegationsPerUser;
        this.delegationsPerIp = delegationsPerIp;
    }

    public boolean allowLogin(String clientIp) {
        return countRequest("login|" + ClientNetwork.of(clientIp)) <= loginsPerMinute;
    }

    public boolean allowRegistration(String clientIp) {
        return countRequest("register|" + ClientNetwork.of(clientIp)) <= registrationsPerMinute;
    }

    /** A user over their own limit does not use up the limit of everyone at the same address. */
    public boolean allowProposal(long userId, String clientIp) {
        return countRequest("proposal-user|" + userId) <= proposalsPerUser
                && countRequest("proposal-ip|" + ClientNetwork.of(clientIp)) <= proposalsPerIp;
    }

    public boolean allowVoteRequest(String sessionKey, String clientIp) {
        return allowBeforeSessionCheck("vote", sessionKey, votesPerUser, clientIp, votesPerIp);
    }

    /** The same limit for all sessions of one user together. */
    public boolean allowVote(long userId) {
        return countRequest("vote-user|" + userId) <= votesPerUser;
    }

    public boolean allowDelegationRequest(String sessionKey, String clientIp) {
        return allowBeforeSessionCheck("delegation", sessionKey, delegationsPerUser, clientIp, delegationsPerIp);
    }

    public boolean allowDelegation(long userId) {
        return countRequest("delegation-user|" + userId) <= delegationsPerUser;
    }

    /**
     * Checked before the session is looked up, so that a flood never reaches the database. The user is not known
     * yet, so the session stands for them. The address is checked first without counting, because otherwise
     * forged sessions could fill the memory with keys.
     */
    private boolean allowBeforeSessionCheck(String action, String sessionKey, int perSession, String clientIp, int perIp) {
        String ipKey = action + "-ip|" + ClientNetwork.of(clientIp);
        return requestsNow(ipKey) < perIp
                && countRequest(action + "-session|" + sessionKey) <= perSession
                && countRequest(ipKey) <= perIp;
    }

    private int requestsNow(String key) {
        Window window = windowsByKey.get(key);
        return window == null || window.isOver(clock.instant()) ? 0 : window.requests();
    }

    /** merge() is atomic per key, so simultaneous requests are all counted. */
    private int countRequest(String key) {
        Instant now = clock.instant();
        return windowsByKey.merge(key, new Window(now, 1), (current, first) ->
                current.isOver(now) ? first : new Window(current.start(), current.requests() + 1)).requests();
    }

    @Scheduled(fixedRate = 60_000)
    public void removeOldWindows() {
        Instant now = clock.instant();
        windowsByKey.values().removeIf(window -> window.isOver(now));
    }

    int trackedKeys() {
        return windowsByKey.size();
    }

    private record Window(Instant start, int requests) {
        boolean isOver(Instant now) {
            return !now.isBefore(start.plus(WINDOW));
        }
    }
}
