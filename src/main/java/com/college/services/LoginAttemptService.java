package com.college.services;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * In-memory login cooldown, keyed by email and IP together so a shared IP is never locked out.
 * Unknown emails are tracked too, so a cooldown does not reveal whether an account exists.
 */
@Service
public class LoginAttemptService {

    private static final int MAX_FAILURES = 5;
    private static final Duration FAILURE_WINDOW = Duration.ofMinutes(5);
    private static final Duration COOLDOWN = Duration.ofSeconds(60);

    private final ConcurrentHashMap<String, Attempts> attemptsByKey = new ConcurrentHashMap<>();
    private final Clock clock;

    public LoginAttemptService(Clock clock) {
        this.clock = clock;
    }

    public boolean isBlocked(String email, String clientIp) {
        Attempts attempts = attemptsByKey.get(key(email, clientIp));
        return attempts != null && attempts.isBlockedAt(clock.instant());
    }

    /**
     * Call before checking the password. Returns false during a cooldown. Otherwise the attempt counts as a
     * failure until recordSuccess(), so simultaneous guesses cannot pass before the first one is counted.
     */
    public boolean tryStartAttempt(String email, String clientIp) {
        Instant now = clock.instant();
        AtomicBoolean allowed = new AtomicBoolean(true);
        // compute() is atomic per key, so simultaneous attempts are all counted.
        attemptsByKey.compute(key(email, clientIp), (key, previous) -> {
            if (previous != null && previous.isBlockedAt(now)) {
                allowed.set(false);
                return previous;
            }
            List<Instant> failures = new ArrayList<>();
            if (previous != null) {
                previous.failures().stream().filter(time -> isRecent(time, now)).forEach(failures::add);
            }
            failures.add(now);
            return failures.size() >= MAX_FAILURES
                    ? new Attempts(List.of(), now.plus(COOLDOWN))
                    : new Attempts(List.copyOf(failures), null);
        });
        return allowed.get();
    }

    public void recordSuccess(String email, String clientIp) {
        attemptsByKey.remove(key(email, clientIp));
    }

    /** Keeps memory bounded when many different emails are tried. */
    @Scheduled(fixedRate = 60_000)
    public void removeStaleEntries() {
        Instant now = clock.instant();
        attemptsByKey.values().removeIf(attempts -> !attempts.isBlockedAt(now)
                && attempts.failures().stream().noneMatch(time -> isRecent(time, now)));
    }

    int trackedKeys() {
        return attemptsByKey.size();
    }

    private static boolean isRecent(Instant failure, Instant now) {
        return !failure.isBefore(now.minus(FAILURE_WINDOW));
    }

    private static String key(String email, String clientIp) {
        return email + "|" + ClientNetwork.of(clientIp);
    }

    private record Attempts(List<Instant> failures, Instant blockedUntil) {
        boolean isBlockedAt(Instant now) {
            return blockedUntil != null && now.isBefore(blockedUntil);
        }
    }
}
