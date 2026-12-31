package com.college.security;

import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/** Sustained load by simultaneous users. Longer run: mvnw test -Dtest=AuthSoakTest -Dsoak.seconds=60 */
class AuthSoakTest extends SecurityTestBase {

    private static final int USERS = 12;
    private static final int REFRESHES = 5;

    @Autowired
    private HikariDataSource dataSource;

    private final Set<String> issuedCookies = ConcurrentHashMap.newKeySet();
    private final AtomicInteger sessions = new AtomicInteger();

    @Test
    void sessionsNeverMixAndNothingLeaks() throws Exception {
        useTheSiteUntil(System.nanoTime() + 2_000_000_000L); // Warm-up, so that loading classes is not measured
        long heapBefore = usedHeapMb();
        long seconds = Long.getLong("soak.seconds", 15);
        long end = System.nanoTime() + seconds * 1_000_000_000;
        ExecutorService pool = Executors.newFixedThreadPool(USERS);
        List<Future<String>> results = new ArrayList<>();
        for (int i = 0; i < USERS; i++) {
            results.add(pool.submit(() -> useTheSiteUntil(end)));
        }
        List<String> openCookies = new ArrayList<>();
        for (Future<String> result : results) {
            openCookies.add(result.get()); // Rethrows a failed assertion
        }
        pool.shutdown();

        assertThat(issuedCookies).as("every session got its own token").hasSize(sessions.get());
        assertNoLeakedConnections();
        long heapAfter = usedHeapMb();
        assertThat(heapAfter - heapBefore).as("heap growth in MB").isLessThan(30);

        // Simulated time: a minute before the end of the 24 hours, and then the end.
        moveTimeForward(86400 - 60);
        for (String cookie : openCookies) {
            assertThat(me(cookie).statusCode()).isEqualTo(200);
        }
        moveTimeForward(60);
        for (String cookie : openCookies) {
            assertRejected(me(cookie), 401, 8);
        }
        System.out.printf("Soak: %d users, %d s, %d sessions, %d DB connections, heap %d -> %d MB%n",
                USERS, seconds, sessions.get(), dataSource.getHikariPoolMXBean().getTotalConnections(), heapBefore, heapAfter);
    }

    private static long usedHeapMb() {
        System.gc();
        return (Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory()) / (1024 * 1024);
    }

    /** Returns the cookie of the last session, which stays open. */
    private String useTheSiteUntil(long end) throws Exception {
        String email = newEmail();
        String cookie = opened(registeredCookie(email));
        while (true) {
            for (int i = 0; i < REFRESHES; i++) {
                assertThat(userIn(me(cookie)).get("email").asText()).isEqualTo(email);
            }
            if (System.nanoTime() > end) {
                return cookie;
            }
            assertThat(logout(cookie).statusCode()).isEqualTo(200);
            String newCookie = opened(cookieOf(login(email, PASSWORD)));
            assertRejected(me(cookie), 401, 8);
            cookie = newCookie;
        }
    }

    private String opened(String cookie) {
        issuedCookies.add(cookie);
        sessions.incrementAndGet();
        return cookie;
    }

    private void assertNoLeakedConnections() throws InterruptedException {
        for (int i = 0; i < 20 && dataSource.getHikariPoolMXBean().getActiveConnections() > 0; i++) {
            Thread.sleep(50);
        }
        assertThat(dataSource.getHikariPoolMXBean().getActiveConnections()).isZero();
        assertThat(dataSource.getHikariPoolMXBean().getThreadsAwaitingConnection()).isZero();
        assertThat(dataSource.getHikariPoolMXBean().getTotalConnections())
                .isLessThanOrEqualTo(dataSource.getMaximumPoolSize());
    }

    private void moveTimeForward(int seconds) {
        jdbc.update("UPDATE tokens SET expires_at = expires_at - ? * INTERVAL '1 second' WHERE user_id IN "
                + "(SELECT id FROM users WHERE email LIKE ?)", seconds, "%" + TEST_DOMAIN);
    }
}
