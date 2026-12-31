package com.college.security;

import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;

/** The real default limits. The clock stands still, so all requests are in the same minute. */
@TestPropertySource(properties = {"proposals.rate-limit.user-per-minute=5", "proposals.rate-limit.ip-per-minute=30"})
class ProposalLimitTest extends ProposalTestBase {

    /** All tests share one address, so each one starts in later, unused minutes. A clock never goes back. */
    private static Instant lastStart = NOW;

    private static Instant nextStart() {
        lastStart = lastStart.plusSeconds(600);
        return lastStart;
    }

    @Test
    void simultaneousRequestsOfOneUserCannotPassTheLimit() throws Exception {
        Instant start = nextStart();
        for (int round = 1; round <= 5; round++) {
            setClock(start.plusSeconds(60L * round));
            assertThat(publishTogether(List.of(cookie), 10)).as("round " + round)
                    .containsOnly(201, 429).filteredOn(status -> status == 201).hasSize(5);
            assertThat(ownProposals()).isEqualTo(5 * round);
        }
    }

    @Test
    void oneUsersLimitDoesNotBlockOthersUntilTheAddressLimit() throws Exception {
        Instant start = nextStart();
        setClock(start);
        for (int user = 1; user <= 6; user++) {
            cookie = registeredCookie(newEmail());
            for (int i = 0; i < 5; i++) {
                assertThat(publish(proposalOpenNow()).statusCode()).as("user " + user).isEqualTo(201);
            }
            assertRejected(publish(proposalOpenNow()), 429, 7); // Must not count towards the address limit
        }
        cookie = registeredCookie(newEmail());
        assertRejected(publish(proposalOpenNow()), 429, 7); // 30 from this address
        assertThat(get("/proposals").statusCode()).isEqualTo(200); // Reading is not limited

        setClock(start.plusSeconds(59));
        assertRejected(publish(proposalOpenNow()), 429, 7);
        setClock(start.plusSeconds(60));
        assertThat(publish(proposalOpenNow()).statusCode()).isEqualTo(201);
    }

    @Test
    void simultaneousRequestsOfManyUsersCannotPassTheAddressLimit() throws Exception {
        setClock(nextStart());
        List<String> cookies = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            cookies.add(registeredCookie(newEmail()));
        }
        assertThat(publishTogether(cookies, 5)).containsOnly(201, 429)
                .filteredOn(status -> status == 201).hasSize(30);
    }

    private List<Integer> publishTogether(List<String> cookies, int requestsEach) throws Exception {
        String body = json.writeValueAsString(proposalOpenNow());
        List<CompletableFuture<HttpResponse<String>>> requests = new ArrayList<>();
        for (int i = 0; i < requestsEach; i++) {
            for (String sender : cookies) {
                requests.add(http.sendAsync(request("/proposals").header("Cookie", sender)
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString()));
            }
        }
        return requests.stream().map(CompletableFuture::join).map(HttpResponse::statusCode).toList();
    }

    private static Object proposalOpenNow() {
        var body = proposalWith("openNow", true);
        body.put("closesAt", NOW.plusSeconds(86_400).toString());
        return body;
    }
}
