package com.college.security;

import com.college.services.DelegationStreamService;
import com.college.services.ProposalStreamService;
import com.fasterxml.jackson.databind.JsonNode;
import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.BooleanSupplier;

import static org.assertj.core.api.Assertions.assertThat;

/** Live delegations, and what delegation changes do to live results. */
@ExtendWith(OutputCaptureExtension.class)
class DelegationStreamTest extends DelegationTestBase {

    private static final int STREAMS_PER_USER = 5;

    @Autowired
    private ProposalStreamService proposalStreams;
    @Autowired
    private DelegationStreamService delegationStreams;
    @Autowired
    private HikariDataSource pool;

    private final List<EventStream> opened = new ArrayList<>();

    @AfterEach
    void closeStreams() throws Exception {
        for (EventStream stream : opened) {
            stream.close();
        }
        waitUntil(this::nothingIsOpen);
    }

    @Test
    void aViewerOfAProposalFollowsEveryDelegationChange() throws Exception {
        Member noa = member("נועה");
        Member omer = member("עומר");
        Member yael = member("יעל");
        long id = openProposal();
        long scheduled = insert("SAFETY", "COMMUNITY", CLOSES, CLOSES.plusSeconds(60));
        int eligible = eligible();
        voteAs(yael, id, FOR);
        EventStream noasPage = watch(noa, id);
        EventStream omersPage = watch(omer, id);
        EventStream early = watch(noa, scheduled);
        assertEvent(noasPage, "1/1/0/0", eligible, "NOT_COUNTED: נועה YOU");
        assertEvent(omersPage, "1/1/0/0", eligible, "NOT_COUNTED: עומר YOU");
        early.nextTally();

        delegate(omer, yael); // Somebody else's change: Noa sees the new total and her own unchanged vote
        assertEvent(noasPage, "1/2/0/0", eligible, "NOT_COUNTED: נועה YOU");
        assertEvent(omersPage, "1/2/0/0", eligible, "VOTED_DELEGATED FOR: עומר YOU, יעל DECIDED FOR");
        early.nextTally();

        delegate(noa, omer);
        assertEvent(noasPage, "1/3/0/0", eligible, "VOTED_DELEGATED FOR: נועה YOU, עומר FORWARDED, יעל DECIDED FOR");
        assertEvent(omersPage, "1/3/0/0", eligible, "VOTED_DELEGATED FOR: עומר YOU, יעל DECIDED FOR");
        assertThat(describe(early.nextTally().get("myVote"))).isEqualTo("NOT_COUNTED: נועה YOU, עומר NOT_VOTED, יעל NOT_VOTED");

        cancelDelegation(omer);
        assertEvent(noasPage, "1/1/0/0", eligible, "NOT_COUNTED: נועה YOU, עומר NOT_VOTED");
        assertEvent(omersPage, "1/1/0/0", eligible, "NOT_COUNTED: עומר YOU");
        early.nextTally();

        cancelDelegation(omer); // Nothing to cancel, and the same delegate again
        delegate(noa, omer);
        bodyOf(choose(omer, noa.id()), 409);
        noasPage.assertQuiet();
    }

    @Test
    void aViewerSeesTheDelegatesVoteAtOnce() throws Exception {
        Member noa = member("נועה");
        Member omer = member("עומר");
        long id = openProposal();
        int eligible = eligible();
        delegate(noa, omer);
        EventStream noasPage = watch(noa, id);
        EventStream omersPage = watch(omer, id);
        assertEvent(noasPage, "0/0/0/0", eligible, "NOT_COUNTED: נועה YOU, עומר NOT_VOTED");
        omersPage.nextTally();

        voteAs(omer, id, AGAINST);
        assertEvent(noasPage, "0/0/1/2", eligible, "VOTED_DELEGATED AGAINST: נועה YOU, עומר DECIDED AGAINST");
        assertEvent(omersPage, "0/0/1/2", eligible, "VOTED_DIRECT AGAINST: עומר YOU AGAINST");
        voteAs(omer, id, FOR);
        assertEvent(noasPage, "1/2/0/0", eligible, "VOTED_DELEGATED FOR: נועה YOU, עומר DECIDED FOR");
        omersPage.nextTally();
        voteAs(noa, id, AGAINST);
        assertEvent(noasPage, "1/1/1/1", eligible, "VOTED_DIRECT AGAINST: נועה YOU AGAINST, עומר BYPASSED");
        assertEvent(omersPage, "1/1/1/1", eligible, "VOTED_DIRECT FOR: עומר YOU FOR"); // Never Noa's vote

        cancelVoteAs(noa, id);
        noasPage.nextTally();
        omersPage.nextTally();
        setClock(CLOSES); // The final event holds the frozen vote of each viewer
        JsonNode last = noasPage.nextTally();
        assertThat(last.get("tally").get("isFinal").asBoolean()).isTrue();
        assertThat(last.get("myVote")).isEqualTo(proposalAs(noa, id).get("myVote"));
        assertThat(describe(last.get("myVote"))).isEqualTo("VOTED_DELEGATED FOR: נועה YOU, עומר DECIDED FOR");
        assertThat(describe(omersPage.nextTally().get("myVote"))).isEqualTo("VOTED_DIRECT FOR: עומר YOU FOR");
        noasPage.assertEnded();
        omersPage.assertEnded();
    }

    @Test
    void aDelegateSeesIncomingDelegationsLive() throws Exception {
        Member noa = member("נועה");
        Member omer = member("עומר");
        Member yael = member("יעל");
        Member other = member("דן");
        EventStream stream = watchDelegations(yael);
        assertThat(stream.response.statusCode()).isEqualTo(200);
        assertThat(stream.response.headers().firstValue("Content-Type").orElse("")).startsWith("text/event-stream");
        assertThat(stream.response.headers().firstValue("Cache-Control")).contains("no-store");
        assertThat(stream.response.headers().firstValue("X-Accel-Buffering")).contains("no");
        EventStream others = watchDelegations(other);
        assertIncoming(stream.nextDelegation(), 0, 0);
        JsonNode nobody = others.nextDelegation();

        delegate(omer, yael);
        assertIncoming(stream.nextDelegation(), 1, 1, omer.name() + " 0");
        delegate(noa, omer);
        JsonNode latest = stream.nextDelegation();
        assertIncoming(latest, 1, 2, omer.name() + " 1");
        JsonNode state = delegations(yael);
        for (String field : List.of("delegate", "outgoingChain", "incoming", "serverTime")) {
            assertThat(latest.get(field)).isEqualTo(state.get(field)); // The same as GET
        }
        cancelDelegation(omer);
        assertIncoming(stream.nextDelegation(), 0, 0);
        stream.assertQuiet();

        for (int i = 0; i < 3; i++) { // An uninvolved member is told to refresh, but learns nothing about the others
            assertThat(others.nextDelegation()).isEqualTo(nobody);
        }
    }

    @Test
    void aDelegatorSeesTheChainBehindTheDelegateLive() throws Exception {
        Member noa = member("נועה");
        Member omer = member("עומר");
        Member yael = member("יעל");
        delegate(noa, omer);
        EventStream stream = watchDelegations(noa);
        assertThat(names(stream.nextDelegation().get("outgoingChain"))).containsExactly("עומר");
        delegate(omer, yael);
        assertThat(names(stream.nextDelegation().get("outgoingChain"))).containsExactly("עומר", "יעל");
    }

    /** Whatever order the updates are made in, the last one is the truth. */
    @Test
    void theLastUpdateAfterManySimultaneousChangesIsCorrect() throws Exception {
        Member yael = member("יעל");
        long id = openProposal();
        voteAs(yael, id, FOR);
        List<Member> members = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            members.add(member("חבר " + i));
        }
        EventStream page = watch(yael, id);
        EventStream stream = watchDelegations(yael);
        List<CompletableFuture<HttpResponse<String>>> requests = new ArrayList<>();
        for (int i = 0; i < 48; i++) {
            Member from = members.get(i % 6);
            requests.add(http.sendAsync(i % 4 == 1 ? request("/delegations/me").header("Cookie", from.cookie()).DELETE().build()
                    : delegateRequest(from.cookie(), "{\"delegateId\":" + yael.id() + "}").build(), HttpResponse.BodyHandlers.ofString()));
        }
        assertThat(requests.stream().map(CompletableFuture::join).map(HttpResponse::statusCode)).containsOnly(200);
        assertThat(page.lastTally().get("tally")).isEqualTo(proposalAs(yael, id).get("tally"));
        JsonNode last = stream.nextDelegation();
        while (!last.get("incoming").equals(delegations(yael).get("incoming"))) {
            last = stream.nextDelegation(); // Fails when the events end without the current state
        }
    }

    @Test
    void oneMemberCanOpenOnlyAFewDelegationStreams() throws Exception {
        Member noa = member("נועה");
        for (int i = 0; i < 2 * STREAMS_PER_USER; i++) { // Moving between pages never reaches the limit
            EventStream stream = watchDelegations(noa);
            assertThat(stream.response.statusCode()).as("page " + i).isEqualTo(200);
            stream.nextDelegation();
            stream.close();
        }
        waitUntil(this::nothingIsOpen);
        long id = openProposal();
        for (int i = 0; i < STREAMS_PER_USER; i++) {
            assertThat(watchDelegations(noa).response.statusCode()).isEqualTo(200);
            assertThat(watch(noa, id).response.statusCode()).isEqualTo(200); // Each kind has its own limit
        }
        assertRefused(get(noa, "/delegations/stream"), 429, 14, ProposalStreamTest.LIMIT_MESSAGE);
        assertThat(watchDelegations(member("עומר")).response.statusCode()).isEqualTo(200);
    }

    /** 30 streams on a pool of 10 connections. */
    @Test
    void openStreamsHoldNoDatabaseConnectionAndAreForgotten(CapturedOutput output) throws Exception {
        long id = openProposal();
        List<Member> viewers = List.of(member("נועה"), member("עומר"), member("יעל"));
        List<EventStream> pages = new ArrayList<>();
        List<EventStream> cards = new ArrayList<>();
        for (Member viewer : viewers) {
            for (int i = 0; i < STREAMS_PER_USER; i++) {
                pages.add(watch(viewer, id));
                cards.add(watchDelegations(viewer));
            }
        }
        for (int i = 0; i < pages.size(); i++) {
            pages.get(i).nextTally();
            cards.get(i).nextDelegation();
        }
        assertThat(proposalStreams.openStreams()).isEqualTo(15).isGreaterThan(pool.getMaximumPoolSize());
        assertThat(delegationStreams.openStreams()).isEqualTo(15);
        waitUntil(() -> pool.getHikariPoolMXBean().getActiveConnections() == 0);

        delegate(viewers.get(0), viewers.get(1));
        for (int i = 0; i < pages.size(); i++) {
            pages.get(i).nextTally();
            cards.get(i).nextDelegation();
        }
        waitUntil(() -> pool.getHikariPoolMXBean().getActiveConnections() == 0);

        delegationStreams.sendHeartbeats();
        waitUntil(() -> cards.stream().allMatch(stream -> stream.comments.get() >= 1));
        for (EventStream stream : opened) {
            stream.close();
        }
        waitUntil(this::nothingIsOpen);
        assertThat(output).doesNotContain("ERROR").doesNotContain("Exception");
    }

    /** Viewers whose connection is open but who never read, until the server is stuck while writing to them. */
    @Test
    void viewersWhoNeverReadDelayNobodyElse() throws Exception {
        long id = openProposal();
        Member reader = member("נועה");
        Member delegate = member("עומר");
        List<Socket> stalled = new ArrayList<>();
        try {
            for (int i = 0; i < 2; i++) {
                Member viewer = member("תקוע");
                for (int j = 0; j < STREAMS_PER_USER; j++) {
                    stalled.add(stalledRequest("/proposals/" + id + "/stream", viewer));
                    stalled.add(stalledRequest("/delegations/stream", viewer));
                }
            }
            waitUntil(() -> proposalStreams.openStreams() == 10 && delegationStreams.openStreams() == 10);
            waitUntil(() -> {
                for (int i = 0; i < 100; i++) {
                    proposalStreams.sendHeartbeats();
                    delegationStreams.sendHeartbeats();
                    proposalStreams.publish(id);
                    delegationStreams.publish();
                }
                return stuckSenders() >= 20;
            });
            EventStream page = watch(reader, id);
            EventStream card = watchDelegations(reader);
            page.nextTally();
            card.nextDelegation();
            long start = System.nanoTime();
            voteAs(delegate, id, FOR);
            page.nextTally();
            delegate(reader, delegate);
            page.nextTally();
            card.nextDelegation();
            assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(2));
            assertThat(stuckSenders()).isGreaterThanOrEqualTo(20);
        } finally {
            for (Socket socket : stalled) {
                socket.close();
            }
        }
    }

    private Socket stalledRequest(String path, Member viewer) throws Exception {
        Socket socket = new Socket();
        socket.setReceiveBufferSize(1024);
        socket.connect(new InetSocketAddress("localhost", port));
        socket.getOutputStream().write(("GET " + path + " HTTP/1.1\r\nHost: localhost\r\nCookie: " + viewer.cookie()
                + "\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
        return socket;
    }

    private static long stuckSenders() {
        return Thread.getAllStackTraces().entrySet().stream().filter(thread -> thread.getKey().getName().endsWith("-send")
                && Arrays.stream(thread.getValue()).anyMatch(frame -> frame.getMethodName().equals("doWrite"))).count();
    }

    private boolean nothingIsOpen() {
        proposalStreams.sendHeartbeats(); // Finds the closed connections
        delegationStreams.sendHeartbeats();
        return proposalStreams.openStreams() + delegationStreams.openStreams() == 0;
    }

    private static void assertEvent(EventStream stream, String totals, int eligible, String myVote) throws Exception {
        JsonNode event = stream.nextTally();
        assertTotals(event.get("tally"), totals, eligible);
        assertThat(describe(event.get("myVote"))).isEqualTo(myVote);
    }

    private static void assertIncoming(JsonNode event, int direct, int total, String... delegators) {
        JsonNode incoming = event.get("incoming");
        assertThat(incoming.get("directCount").asInt()).isEqualTo(direct);
        assertThat(incoming.get("totalDelegatedCount").asInt()).isEqualTo(total);
        assertThat(incoming.get("effectiveVotingPower").asInt()).isEqualTo(total + 1);
        List<String> real = new ArrayList<>();
        incoming.get("directDelegators").forEach(d -> real.add(d.get("fullName").asText() + " " + d.get("transitiveBehindCount")));
        assertThat(real).containsExactly(delegators);
    }

    private EventStream watch(Member viewer, long id) throws Exception {
        return open(viewer, "/proposals/" + id + "/stream");
    }

    private EventStream watchDelegations(Member viewer) throws Exception {
        return open(viewer, "/delegations/stream");
    }

    private EventStream open(Member viewer, String path) throws Exception {
        EventStream stream = new EventStream(http, request(path).header("Cookie", viewer.cookie())
                .header("Accept", "text/event-stream").header("Origin", ORIGIN).GET().build());
        opened.add(stream);
        return stream;
    }

    private static void waitUntil(BooleanSupplier condition) throws InterruptedException {
        long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
        while (!condition.getAsBoolean()) {
            assertThat(System.nanoTime()).as("waited too long").isLessThan(deadline);
            Thread.sleep(50);
        }
    }
}
