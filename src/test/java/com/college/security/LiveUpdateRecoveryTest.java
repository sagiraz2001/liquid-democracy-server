package com.college.security;

import com.college.repositories.DelegationRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doAnswer;

class LiveUpdateRecoveryTest extends DelegationTestBase {

    @MockitoSpyBean
    private DelegationRepository delegations;

    /** The change is stored but the live update cannot be read. Viewers must still get it, without another change. */
    @Test
    void viewersGetAnUpdateThatFailedTheFirstTime() throws Exception {
        Member noa = member("נועה");
        Member omer = member("עומר");
        long id = openProposal();
        try (EventStream page = new EventStream(http, request("/proposals/" + id + "/stream").header("Cookie", noa.cookie()).GET().build());
             EventStream card = new EventStream(http, request("/delegations/stream").header("Cookie", omer.cookie()).GET().build())) {
            page.nextTally();
            card.nextDelegation();
            AtomicInteger failures = new AtomicInteger();
            doAnswer(call -> {
                if (Thread.currentThread().getName().endsWith("-read") && failures.incrementAndGet() <= 2) {
                    throw new DataAccessResourceFailureException("connection lost");
                }
                return call.callRealMethod();
            }).when(delegations).loadCommunity();

            delegate(noa, omer);
            assertThat(describe(page.nextTally().get("myVote"))).isEqualTo("NOT_COUNTED: נועה YOU, עומר NOT_VOTED");
            assertThat(card.nextDelegation().get("incoming").get("directCount").asInt()).isEqualTo(1);
            assertThat(failures.get()).isGreaterThan(2);
        }
    }

    /** Possible only with direct SQL, such as removing demo data. The server must not look for it forever. */
    @Test
    @ExtendWith(OutputCaptureExtension.class)
    void aStreamEndsWhenItsProposalNoLongerExists(CapturedOutput output) throws Exception {
        Member noa = member("נועה");
        Member omer = member("עומר");
        long id = openProposal();
        try (EventStream page = new EventStream(http, request("/proposals/" + id + "/stream").header("Cookie", noa.cookie()).GET().build())) {
            page.nextTally();
            jdbc.update("DELETE FROM proposals WHERE id = ?", id);
            delegate(noa, omer);
            page.assertEnded();
        }
        assertThat(output.toString()).doesNotContain("Could not refresh");
    }
}
