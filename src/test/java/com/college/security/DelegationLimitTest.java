package com.college.security;

import com.college.repositories.TokenRepository;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

/** The real default limits. The clock stands still, so all requests are in the same minute. */
@TestPropertySource(properties = {"delegations.rate-limit.user-per-minute=30", "delegations.rate-limit.ip-per-minute=120"})
class DelegationLimitTest extends DelegationTestBase {

    /** All tests share one address, so each one starts in later, unused minutes. A clock never goes back. */
    private static Instant lastStart = NOW;

    /** Every request looks up its session first, so an unused spy means that the database was not reached. */
    @MockitoSpyBean
    private TokenRepository tokens;

    @Test
    void aMemberOverTheLimitIsStoppedBeforeTheDatabase() throws Exception {
        Instant start = startOfAnUnusedMinute();
        Member noa = member("נועה");
        Member omer = member("עומר");
        for (int i = 0; i < 15; i++) {
            delegate(noa, omer);
            cancelDelegation(noa);
        }
        clearInvocations(tokens);
        for (int i = 0; i < 5; i++) {
            assertDelegationLimited(choose(noa, omer.id()));
            assertDelegationLimited(removeDelegate(noa));
            assertDelegationLimited(putDelegate(noa.cookie(), "{}"));
        }
        verify(tokens, never()).findUserByValidToken(any());
        assertThat(storedDelegate(noa)).isNull();
        delegations(noa); // Reading is not limited

        Member secondSession = new Member(noa.id(), noa.name(), noa.department(), noa.email(), cookieOf(login(noa.email(), PASSWORD)));
        assertDelegationLimited(choose(secondSession, omer.id()));
        delegate(omer, noa); // Others at the same address are not affected

        setClock(start.plusSeconds(60));
        cancelDelegation(omer);
        delegate(noa, omer);
    }

    @Test
    void forgedSessionsAreLimitedPerAddress() throws Exception {
        startOfAnUnusedMinute();
        clearInvocations(tokens);
        for (int i = 0; i < 120; i++) {
            assertRejected(putDelegate("session_token=forged" + i, "{\"delegateId\":1}"), 401, 8);
        }
        assertDelegationLimited(putDelegate("session_token=forged", "{\"delegateId\":1}"));
        verify(tokens, times(120)).findUserByValidToken(any());
    }

    private Instant startOfAnUnusedMinute() {
        lastStart = lastStart.plusSeconds(600);
        setClock(lastStart);
        return lastStart;
    }
}
