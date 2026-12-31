package com.college.security;

import com.college.repositories.TokenRepository;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import java.net.http.HttpResponse;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

/** The real default limits. The clock stands still, so all requests are in the same minute. */
@TestPropertySource(properties = {"votes.rate-limit.user-per-minute=30", "votes.rate-limit.ip-per-minute=120"})
class VoteLimitTest extends VoteTestBase {

    static final String LIMIT_MESSAGE = "יותר מדי שינויי הצבעה. נסו שוב בעוד דקה.";

    /** All tests share one address, so each one starts in later, unused minutes. A clock never goes back. */
    private static Instant lastStart = NOW;

    /** Every vote request looks up its session first, so an unused spy means that the database was not reached. */
    @MockitoSpyBean
    private TokenRepository tokens;

    private static void assertLimited(HttpResponse<String> response) {
        assertRefused(response, 429, 13, LIMIT_MESSAGE);
    }

    @Test
    void aMemberOverTheLimitIsStoppedBeforeTheDatabase() throws Exception {
        Instant start = startOfAnUnusedMinute();
        long id = openProposal();
        for (int i = 0; i < 15; i++) {
            bodyOf(vote(id, i % 2 == 0 ? AGAINST : FOR), 200);
            bodyOf(cancelVote(id), 200);
        }
        clearInvocations(tokens);
        for (int i = 0; i < 5; i++) {
            assertLimited(vote(id, FOR));
            assertLimited(cancelVote(id));
        }
        verify(tokens, never()).findUserByValidToken(any());
        assertThat(storedVotes(id)).isZero();
        assertMyVote(proposalWithId(id).get("myVote"), null); // Reading is not limited

        // A new session does not give the same member a new quota.
        String secondSession = cookieOf(login(email, PASSWORD));
        assertLimited(vote(secondSession, "/proposals/" + id + "/vote", FOR));
        // The refused requests did not use up the quota of others at the same address.
        bodyOf(vote(registeredCookie(newEmail()), "/proposals/" + id + "/vote", FOR), 200);

        setClock(start.plusSeconds(59));
        assertLimited(vote(id, FOR));
        setClock(start.plusSeconds(60));
        assertTally(bodyOf(vote(id, FOR), 200).get("tally"), 2, 0, eligible(CLOSES.plusSeconds(86_400)), false);
    }

    @Test
    void simultaneousRequestsCannotPassEitherLimit() throws Exception {
        startOfAnUnusedMinute();
        long id = openProposal();
        List<String> members = new ArrayList<>(List.of(cookie));
        assertThat(voteTogether(id, members, 40)).containsOnly(200, 429).filteredOn(s -> s == 200).hasSize(30);
        for (int i = 0; i < 5; i++) {
            members.add(registeredCookie(newEmail()));
        }
        // 30 are used, so 90 are left for this address, although five members have 150.
        assertThat(voteTogether(id, members.subList(1, 6), 25)).containsOnly(200, 429)
                .filteredOn(s -> s == 200).hasSize(90);
        assertThat(storedVotes(id)).isLessThanOrEqualTo(6);
    }

    @Test
    void forgedSessionsAreLimitedPerAddress() throws Exception {
        startOfAnUnusedMinute();
        long id = openProposal();
        clearInvocations(tokens);
        for (int i = 0; i < 120; i++) {
            assertRejected(vote("session_token=forged" + i, "/proposals/" + id + "/vote", FOR), 401, 8);
        }
        assertLimited(vote("session_token=forged", "/proposals/" + id + "/vote", FOR));
        verify(tokens, times(120)).findUserByValidToken(any());
    }

    private Instant startOfAnUnusedMinute() {
        lastStart = lastStart.plusSeconds(600);
        setClock(lastStart);
        return lastStart;
    }

    /** Open for a day, because these tests move the clock. */
    @Override
    long openProposal() {
        return insert("SAFETY", "COMMUNITY", NOW.minusSeconds(60), CLOSES.plusSeconds(86_400));
    }

    private List<Integer> voteTogether(long id, List<String> cookies, int requestsEach) {
        List<CompletableFuture<HttpResponse<String>>> requests = new ArrayList<>();
        for (int i = 0; i < requestsEach; i++) {
            for (String sender : cookies) {
                requests.add(http.sendAsync(voteRequest(sender, "/proposals/" + id + "/vote", i % 2 == 0 ? FOR : AGAINST)
                        .build(), HttpResponse.BodyHandlers.ofString()));
            }
        }
        return requests.stream().map(CompletableFuture::join).map(HttpResponse::statusCode).toList();
    }
}
