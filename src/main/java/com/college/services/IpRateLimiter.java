package com.college.services;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Limits requests per IP address in windows of one minute. It is loose, because a whole office can share
 * one address. It stops mass registration and trying one password on many emails, which the cooldown
 * per email (LoginAttemptService) does not see.
 */
@Service
public class IpRateLimiter {

    private static final Duration WINDOW = Duration.ofMinutes(1);

    private final ConcurrentHashMap<String, Window> windowsByKey = new ConcurrentHashMap<>();
    private final Clock clock;
    private final int loginsPerMinute;
    private final int registrationsPerMinute;

    public IpRateLimiter(Clock clock,
                         @Value("${auth.rate-limit.login-per-minute}") int loginsPerMinute,
                         @Value("${auth.rate-limit.register-per-minute}") int registrationsPerMinute) {
        this.clock = clock;
        this.loginsPerMinute = loginsPerMinute;
        this.registrationsPerMinute = registrationsPerMinute;
    }

    public boolean allowLogin(String clientIp) {
        return countRequest("login|" + clientIp) <= loginsPerMinute;
    }

    public boolean allowRegistration(String clientIp) {
        return countRequest("register|" + clientIp) <= registrationsPerMinute;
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
