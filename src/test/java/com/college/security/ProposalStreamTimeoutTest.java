package com.college.security;

import com.college.services.ProposalStreamService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.test.context.TestPropertySource;

import static org.assertj.core.api.Assertions.assertThat;

/** Streams that end after two seconds, and a server that does not check the closing times by itself. */
@ExtendWith(OutputCaptureExtension.class)
@TestPropertySource(properties = {"proposals.stream.max-seconds=2", "proposals.stream.heartbeat-ms=200",
        "proposals.stream.status-check-ms=600000"})
class ProposalStreamTimeoutTest extends VoteTestBase {

    @Autowired
    private ProposalStreamService streams;

    /** The new viewer's request finds out first that the proposal is closed. The others must hear about it too. */
    @Test
    void aViewerWhoJoinsRightAfterTheCloseDoesNotHideItFromTheOthers() throws Exception {
        long id = openProposal();
        bodyOf(vote(id, FOR), 200);
        int eligible = eligible();
        var request = request("/proposals/" + id + "/stream").header("Cookie", cookie).GET().build();
        try (EventStream first = new EventStream(http, request)) {
            assertTally(first.nextTally().get("tally"), 1, 0, eligible, false);
            setClock(CLOSES);
            try (EventStream late = new EventStream(http, request)) {
                assertTally(late.nextTally().get("tally"), 1, 0, eligible, true);
                assertTally(first.nextTally().get("tally"), 1, 0, eligible, true);
                late.assertEnded();
                first.assertEnded();
            }
        }
    }

    /** A stream ends after a while, so that the browser reconnects and its session is checked again. */
    @Test
    void aStreamEndsCleanlyAndAnExpiredSessionCannotReconnect(CapturedOutput output) throws Exception {
        long id = openProposal();
        var request = request("/proposals/" + id + "/stream").header("Cookie", cookie)
                .header("Accept", "text/event-stream").GET();
        try (EventStream stream = new EventStream(http, request.build())) {
            stream.nextTally();
            logout(cookie);
            stream.assertEnded();
            assertThat(stream.comments.get()).isPositive(); // Heartbeats are sent by themselves
        }
        assertThat(streams.openStreams()).isZero();
        assertRejected(send(request), 401, 8);
        assertThat(output).doesNotContain("ERROR").doesNotContain("Exception");
    }
}
