package com.college.security;

import com.college.Main;
import com.college.services.ProposalStreamService;
import com.fasterxml.jackson.databind.JsonNode;
import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.web.servlet.context.ServletWebServerApplicationContext;

import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.BooleanSupplier;

import static org.assertj.core.api.Assertions.assertThat;

@ExtendWith(OutputCaptureExtension.class)
class ProposalStreamTest extends VoteTestBase {

    static final String LIMIT_MESSAGE = "יותר מדי חלונות פתוחים. סגרו חלון ונסו שוב.";
    private static final int STREAMS_PER_USER = 5;

    @Autowired
    private ProposalStreamService streams;
    @Autowired
    private HikariDataSource pool;

    private final List<EventStream> opened = new ArrayList<>();

    @AfterEach
    void closeStreams() throws Exception {
        for (EventStream stream : opened) {
            stream.close();
        }
        waitUntil(() -> {
            streams.sendHeartbeats(); // Finds the closed connections
            return streams.openStreams() == 0;
        });
    }

    @Test
    void aViewerGetsTheCurrentTallyAndThenEveryChange() throws Exception {
        long id = openProposal();
        String voter = registeredCookie(newEmail());
        String path = "/proposals/" + id + "/vote";
        int eligible = eligible();
        bodyOf(vote(id, AGAINST), 200); // Before the viewer joins

        EventStream viewer = watch(cookie, id);
        assertThat(viewer.response.statusCode()).isEqualTo(200);
        assertHeader(viewer, "Content-Type", "text/event-stream");
        assertHeader(viewer, "Cache-Control", "no-store");
        assertHeader(viewer, "X-Accel-Buffering", "no");
        assertHeader(viewer, "X-Content-Type-Options", "nosniff");
        assertHeader(viewer, "Access-Control-Allow-Origin", ORIGIN);
        assertHeader(viewer, "Access-Control-Allow-Credentials", "true");
        JsonNode first = viewer.nextTally();
        assertThat(first.get("proposalId").asLong()).isEqualTo(id);
        assertThat(first.get("status").asText()).isEqualTo("OPEN");
        assertThat(first.get("serverTime").asText()).isEqualTo("2027-01-01T10:00:00Z");
        assertTally(first.get("tally"), 0, 1, eligible, false);

        EventStream second = watch(voter, id);
        assertTally(second.nextTally().get("tally"), 0, 1, eligible, false);
        viewer.assertQuiet(); // A new viewer changes nothing for the others

        bodyOf(vote(voter, path, FOR), 200);
        assertTallies(1, 1, eligible, viewer, second);
        bodyOf(vote(voter, path, AGAINST), 200);
        assertTallies(0, 2, eligible, viewer, second);
        bodyOf(cancelVote(voter, path), 200);
        assertTallies(0, 1, eligible, viewer, second);

        assertNotStarted(vote(insert("SAFETY", "COMMUNITY", CLOSES, CLOSES.plusSeconds(60)), FOR));
        bodyOf(vote(openProposal(), FOR), 200); // Another proposal
        viewer.assertQuiet();
    }

    /** No request is made after the clock moves: the server itself notices the closing time. */
    @Test
    void theFinalResultArrivesByItselfAtTheClosingTime() throws Exception {
        long id = openProposal();
        bodyOf(vote(id, FOR), 200);
        int eligible = eligible();
        EventStream viewer = watch(cookie, id);
        EventStream second = watch(registeredCookie(newEmail()), id);
        assertTally(viewer.nextTally().get("tally"), 1, 0, eligible, false);
        second.nextTally();
        setClock(CLOSES.minusMillis(1));
        Thread.sleep(2500); // Longer than one check
        viewer.assertQuiet();
        assertThat(storedSnapshots(id)).isZero();

        setClock(CLOSES);
        for (EventStream stream : List.of(viewer, second)) {
            JsonNode last = stream.nextTally();
            assertThat(last.get("status").asText()).isEqualTo("CLOSED");
            assertThat(last.get("serverTime").asText()).isEqualTo(CLOSES.toString());
            assertTally(last.get("tally"), 1, 0, eligible + 1, true);
            stream.assertEnded();
        }
        assertThat(storedSnapshots(id)).isEqualTo(1);
        waitUntil(() -> streams.openStreams() == 0);
    }

    @Test
    void aScheduledProposalIsAnnouncedWhenItOpens() throws Exception {
        long id = insert("SAFETY", "COMMUNITY", NOW.plusSeconds(60), CLOSES);
        EventStream viewer = watch(cookie, id);
        assertThat(viewer.nextTally().get("status").asText()).isEqualTo("SCHEDULED");
        setClock(NOW.plusSeconds(60));
        JsonNode opened = viewer.nextTally();
        assertThat(opened.get("status").asText()).isEqualTo("OPEN");
        assertTally(opened.get("tally"), 0, 0, eligible(), false);
    }

    @Test
    void aClosedProposalSendsItsFinalResultAndEnds() throws Exception {
        long id = openProposal();
        bodyOf(vote(id, AGAINST), 200);
        setClock(CLOSES);
        for (int i = 0; i < STREAMS_PER_USER + 2; i++) { // Finished streams do not count towards the limit
            EventStream stream = watch(cookie, id);
            assertThat(stream.response.statusCode()).isEqualTo(200);
            JsonNode last = stream.nextTally();
            assertThat(last.get("status").asText()).isEqualTo("CLOSED");
            assertTally(last.get("tally"), 0, 1, eligible(), true);
            stream.assertEnded();
        }
        assertThat(streams.openStreams()).isZero();
    }

    @Test
    void closedConnectionsAreForgottenWithoutErrorsInTheLog(CapturedOutput output) throws Exception {
        long id = openProposal();
        List<EventStream> viewers = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            EventStream stream = watch(cookie, id);
            stream.nextTally();
            viewers.add(stream);
        }
        assertThat(streams.openStreams()).isEqualTo(4);
        streams.sendHeartbeats();
        waitUntil(() -> viewers.stream().allMatch(stream -> stream.comments.get() >= 1));
        viewers.get(0).assertQuiet(); // A heartbeat is not an event

        for (EventStream stream : viewers.subList(0, 3)) {
            stream.close();
        }
        waitUntil(() -> {
            streams.sendHeartbeats();
            return streams.openStreams() == 1;
        });
        bodyOf(vote(id, FOR), 200);
        assertTally(viewers.get(3).nextTally().get("tally"), 1, 0, eligible(), false);
        Thread.sleep(300);
        assertThat(output).doesNotContain("ERROR").doesNotContain("Exception");
    }

    @Test
    void oneMemberCanOpenOnlyAFewStreams() throws Exception {
        long id = openProposal();
        String other = registeredCookie(newEmail());
        List<CompletableFuture<EventStream>> attempts = new ArrayList<>();
        for (int i = 0; i < 12; i++) {
            attempts.add(CompletableFuture.supplyAsync(() -> watch(cookie, id)));
        }
        List<Integer> statuses = attempts.stream().map(CompletableFuture::join).map(s -> s.response.statusCode()).toList();
        assertThat(statuses).containsOnly(200, 429).filteredOn(status -> status == 200).hasSize(STREAMS_PER_USER);
        assertThat(streams.openStreams()).isEqualTo(STREAMS_PER_USER);
        assertRefused(send(request("/proposals/" + id + "/stream").header("Cookie", cookie)
                .header("Accept", "text/event-stream").GET()), 429, 14, LIMIT_MESSAGE);
        assertThat(watch(other, id).response.statusCode()).isEqualTo(200); // Another member is not affected
    }

    /** Moving between pages closes the old stream, but the server learns it only when it writes to it. */
    @Test
    void openingOnePageAfterAnotherNeverReachesTheLimit() throws Exception {
        long id = openProposal();
        for (int i = 0; i < 3 * STREAMS_PER_USER; i++) {
            EventStream stream = watch(cookie, id);
            assertThat(stream.response.statusCode()).as("page " + i).isEqualTo(200);
            stream.nextTally();
            stream.close();
        }
    }

    /** More streams than database connections, and the pool is still completely free. */
    @Test
    void openStreamsHoldNoDatabaseConnection() throws Exception {
        long id = openProposal();
        for (int member = 0; member < 3; member++) {
            String viewer = registeredCookie(newEmail());
            for (int i = 0; i < STREAMS_PER_USER; i++) {
                watch(viewer, id).nextTally();
            }
        }
        assertThat(streams.openStreams()).isEqualTo(15).isGreaterThan(pool.getMaximumPoolSize());
        waitUntil(() -> pool.getHikariPoolMXBean().getActiveConnections() == 0);
        bodyOf(vote(id, FOR), 200);
        for (EventStream stream : opened) {
            assertThat(stream.nextTally().get("tally").get("forTotal").asInt()).isEqualTo(1);
        }
        waitUntil(() -> pool.getHikariPoolMXBean().getActiveConnections() == 0);
    }

    /** Whatever order the updates are sent in, the last one a viewer gets is the truth. */
    @ParameterizedTest
    @ValueSource(ints = {1, 2, 3})
    void theLastUpdateAfterManySimultaneousVotesIsCorrect(int round) throws Exception {
        long id = openProposal();
        List<String> members = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            members.add(registeredCookie(newEmail()));
        }
        EventStream viewer = watch(cookie, id);
        List<CompletableFuture<HttpResponse<String>>> requests = new ArrayList<>();
        for (int i = 0; i < 60; i++) {
            requests.add(http.sendAsync(voteRequest(members.get(i % 6), "/proposals/" + id + "/vote",
                    i < 54 && i % 4 < 2 ? AGAINST : FOR).build(), HttpResponse.BodyHandlers.ofString()));
        }
        CompletableFuture.allOf(requests.toArray(CompletableFuture[]::new)).join();
        JsonNode expected = proposalWithId(id).get("tally");
        assertThat(viewer.lastTally().get("tally")).isEqualTo(expected);
    }

    /** Otherwise a graceful shutdown would wait 30 seconds for the open streams. */
    @Test
    void anOpenStreamDoesNotDelayTheShutdown() throws Exception {
        int testServerPort = port;
        ServletWebServerApplicationContext server = (ServletWebServerApplicationContext)
                new SpringApplicationBuilder(Main.class).profiles("test").run("--server.port=0");
        try {
            port = server.getWebServer().getPort();
            long id = published(openUntil(Instant.now().plusSeconds(3600))).get("id").asLong();
            EventStream viewer = watch(cookie, id);
            viewer.nextTally();
            long start = System.nanoTime();
            server.close();
            assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(8));
            viewer.assertEnded();
        } finally {
            server.close();
            port = testServerPort;
        }
    }

    private EventStream watch(String viewer, long id) {
        try {
            EventStream stream = new EventStream(http, request("/proposals/" + id + "/stream").header("Cookie", viewer)
                    .header("Accept", "text/event-stream").header("Origin", ORIGIN).GET().build());
            synchronized (opened) {
                opened.add(stream);
            }
            return stream;
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static void assertTallies(int votesFor, int votesAgainst, int eligible, EventStream... viewers) throws Exception {
        for (EventStream viewer : viewers) {
            assertTally(viewer.nextTally().get("tally"), votesFor, votesAgainst, eligible, false);
        }
    }

    private static void assertHeader(EventStream stream, String name, String value) {
        assertThat(stream.response.headers().firstValue(name).orElse("")).as(name).startsWith(value);
    }

    private static void waitUntil(BooleanSupplier condition) throws InterruptedException {
        long deadline = System.nanoTime() + Duration.ofSeconds(8).toNanos();
        while (!condition.getAsBoolean()) {
            assertThat(System.nanoTime()).as("waited too long").isLessThan(deadline);
            Thread.sleep(50);
        }
    }
}
