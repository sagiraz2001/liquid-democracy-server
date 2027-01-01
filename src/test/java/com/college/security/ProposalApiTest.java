package com.college.security;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class ProposalApiTest extends ProposalTestBase {

    @ParameterizedTest
    @ValueSource(strings = {"2030-01-01T00:00:00Z", "2000-01-01T00:00:00Z", "not a time"})
    void openNowStartsAtTheServerTimeAndIgnoresTheClientsOpeningTime(String clientOpening) throws Exception {
        Map<String, Object> body = proposalWith("openNow", true);
        body.put("opensAt", clientOpening);
        JsonNode response = bodyOf(publish(body), 201);

        assertThat(response.get("success").asBoolean()).isTrue();
        assertThat(response.get("errorCode").isNull()).isTrue();
        assertThat(response.get("serverTime").asText()).isEqualTo("2027-01-01T10:00:00Z");
        JsonNode proposal = response.get("proposal");
        assertThat(proposal.properties()).extracting(Map.Entry::getKey).containsExactlyInAnyOrder("id", "title",
                "description", "topic", "status", "createdByName", "createdByDepartment", "isMine", "opensAt",
                "closesAt", "createdAt", "tally", "myVote");
        assertThat(proposal.get("title").asText()).isEqualTo(TITLE);
        assertThat(proposal.get("description").asText()).isEqualTo(DESCRIPTION);
        assertThat(proposal.get("topic").asText()).isEqualTo("SAFETY");
        assertThat(proposal.get("status").asText()).isEqualTo("OPEN");
        assertThat(proposal.get("createdByName").asText()).isEqualTo("דנה לוי");
        assertThat(proposal.get("createdByDepartment").isNull()).isTrue();
        assertThat(proposal.get("isMine").asBoolean()).isTrue();
        assertThat(proposal.get("opensAt").asText()).isEqualTo("2027-01-01T10:00:00Z");
        assertThat(proposal.get("closesAt").asText()).isEqualTo("2027-01-01T12:00:00Z");
        assertThat(proposal.get("createdAt").asText()).isEqualTo("2027-01-01T10:00:00Z");

        // Reading it back gives exactly the same proposal, alone and in the list.
        String id = proposal.get("id").asText();
        JsonNode read = bodyOf(get("/proposals/" + id), 200);
        assertThat(read.get("proposal")).isEqualTo(proposal);
        assertThat(read.get("serverTime").asText()).isEqualTo("2027-01-01T10:00:00Z");
        assertThat(bodyOf(get("/proposals"), 200).get("proposals")).contains(proposal);
    }

    @Test
    void openNowKeepsItsStatusAtAnySubMillisecondTime() throws Exception {
        // PostgreSQL rounds to microseconds, which could move the opening into the future.
        setClock(NOW.plusNanos(123_999_999));
        JsonNode proposal = published(proposalWith("openNow", true));
        assertThat(proposal.get("opensAt").asText()).isEqualTo("2027-01-01T10:00:00.123Z");
        assertThat(proposal.get("status").asText()).isEqualTo("OPEN");
    }

    @Test
    void futureProposalIsScheduledAndOffsetsAreConvertedToUtc() throws Exception {
        Map<String, Object> body = proposalWith("opensAt", "2027-01-02T10:00:00+02:00");
        body.put("closesAt", "2027-01-03T10:00:00+02:00");
        body.remove("openNow"); // Omitted means false
        JsonNode proposal = published(body);
        assertThat(proposal.get("status").asText()).isEqualTo("SCHEDULED");
        assertThat(proposal.get("opensAt").asText()).isEqualTo("2027-01-02T08:00:00Z");
        assertThat(proposal.get("closesAt").asText()).isEqualTo("2027-01-03T08:00:00Z");
    }

    /** Four ways to write the same two moments. In UTC, the opening is on the next day. */
    @ParameterizedTest
    @CsvSource({"2027-01-02T00:30:00Z,2027-01-02T01:30:00Z", "2027-01-02T02:30:00+02:00,2027-01-02T03:30:00+02:00",
            "2027-01-01T19:30:00-05:00,2027-01-01T20:30:00-05:00", "2027-01-02T06:15:00+05:45,2027-01-01T20:30:00-05:00"})
    void theOffsetNeverChangesTheMoment(String opensAt, String closesAt) throws Exception {
        Map<String, Object> body = proposalWith("opensAt", opensAt);
        body.put("closesAt", closesAt);
        JsonNode proposal = published(body);
        assertThat(proposal.get("opensAt").asText()).isEqualTo("2027-01-02T00:30:00Z");
        assertThat(proposal.get("closesAt").asText()).isEqualTo("2027-01-02T01:30:00Z");

        String path = "/proposals/" + proposal.get("id");
        Map<String, String> expected = Map.of("2027-01-02T00:29:59Z", "SCHEDULED", "2027-01-02T00:30:00Z", "OPEN",
                "2027-01-02T01:29:59Z", "OPEN", "2027-01-02T01:30:00Z", "CLOSED");
        for (var moment : expected.entrySet()) {
            setClock(Instant.parse(moment.getKey()));
            assertThat(bodyOf(get(path), 200).get("proposal").get("status").asText())
                    .as(moment.getKey()).isEqualTo(moment.getValue());
        }
    }

    @Test
    void eachOfTwoMembersOwnsOnlyTheirProposal() throws Exception {
        String cookieA = cookie;
        String cookieB = registeredCookie(newEmail());
        long idA = published(proposal()).get("id").asLong();
        cookie = cookieB;
        long idB = published(proposal()).get("id").asLong();
        for (String viewer : List.of(cookieA, cookieB)) {
            cookie = viewer;
            long own = viewer.equals(cookieA) ? idA : idB;
            for (long id : List.of(idA, idB)) {
                assertThat(bodyOf(get("/proposals/" + id), 200).get("proposal").get("isMine").asBoolean())
                        .isEqualTo(id == own);
            }
            int seen = 0;
            for (JsonNode proposal : bodyOf(get("/proposals"), 200).get("proposals")) {
                long id = proposal.get("id").asLong();
                assertThat(proposal.get("isMine").asBoolean()).isEqualTo(id == own);
                seen += id == idA || id == idB ? 1 : 0;
            }
            assertThat(seen).isEqualTo(2);
        }
    }

    @Test
    void anotherMemberSeesTheProposalButItIsNotTheirs() throws Exception {
        Map<String, Object> creator = registration(newEmail(), PASSWORD);
        creator.put("department", "תחזוקה");
        String viewer = cookie;
        cookie = cookieOf(postJson("/auth/register", creator));
        String id = published(proposal()).get("id").asText();
        cookie = viewer;
        JsonNode proposal = bodyOf(get("/proposals/" + id), 200).get("proposal");
        assertThat(proposal.get("isMine").asBoolean()).isFalse();
        assertThat(proposal.get("createdByDepartment").asText()).isEqualTo("תחזוקה");
    }

    /** The status is computed in Java and the filter, counts and order in SQL: both must agree at every boundary. */
    @ParameterizedTest
    @CsvSource({"-1000,SCHEDULED", "-1,SCHEDULED", "0,OPEN", "1,OPEN", "3599000,OPEN", "3599999,OPEN",
            "3600000,CLOSED", "3601000,CLOSED"})
    void statusFollowsTheServerClockExactly(long millisAfterOpening, String expected) throws Exception {
        Instant opensAt = NOW.plusSeconds(3600);
        long id = published(proposal()).get("id").asLong();
        setClock(NOW.minusSeconds(1000));
        setClock(opensAt.plusMillis(millisAfterOpening));

        assertThat(bodyOf(get("/proposals/" + id), 200).get("proposal").get("status").asText()).isEqualTo(expected);
        for (String status : List.of("OPEN", "SCHEDULED", "CLOSED")) {
            assertThat(listedIds("?status=" + status, List.of(id)))
                    .as(status).isEqualTo(status.equals(expected) ? List.of(id) : List.of());
        }
        for (JsonNode proposal : bodyOf(get("/proposals?status=" + expected), 200).get("proposals")) {
            assertThat(proposal.get("status").asText()).isEqualTo(expected);
        }
    }

    @Test
    void listIsOrderedByUrgencyAndFiltered() throws Exception {
        long closedLongAgo = insert("SAFETY", "COMMUNITY", NOW.minusSeconds(9000), NOW.minusSeconds(8000));
        long opensLater = insert("GENERAL", "COMMUNITY", NOW.plusSeconds(200), NOW.plusSeconds(300));
        long closesLater = insert("SAFETY", "COMMUNITY", NOW.minusSeconds(50), NOW.plusSeconds(900));
        long closedJustNow = insert("GENERAL", "COMMUNITY", NOW.minusSeconds(9500), NOW);
        long closesSoon = insert("GENERAL", "COMMUNITY", NOW.minusSeconds(10), NOW.plusSeconds(60));
        long opensSoon = insert("SAFETY", "COMMUNITY", NOW.plusSeconds(100), NOW.plusSeconds(9000));
        List<Long> own = List.of(closedLongAgo, opensLater, closesLater, closedJustNow, closesSoon, opensSoon);

        assertThat(listedIds("", own))
                .containsExactly(closesSoon, closesLater, opensSoon, opensLater, closedJustNow, closedLongAgo);
        assertThat(listedIds("?status=OPEN", own)).containsExactly(closesSoon, closesLater);
        assertThat(listedIds("?status=SCHEDULED", own)).containsExactly(opensSoon, opensLater);
        assertThat(listedIds("?status=CLOSED", own)).containsExactly(closedJustNow, closedLongAgo);
        assertThat(listedIds("?topic=SAFETY", own)).containsExactly(closesLater, opensSoon, closedLongAgo);
        assertThat(listedIds("?topic=SAFETY&status=OPEN", own)).containsExactly(closesLater);
        assertThat(listedIds("?topic=WELFARE", own)).isEmpty();
    }

    @Test
    void countsCoverTheWholeCommunityWhateverTheFilterIs() throws Exception {
        JsonNode before = bodyOf(get("/proposals"), 200).get("counts");
        for (int i = 0; i < 3; i++) {
            insert("SAFETY", "COMMUNITY", NOW.minusSeconds(10), NOW.plusSeconds(10));
        }
        insert("GENERAL", "COMMUNITY", NOW.plusSeconds(10), NOW.plusSeconds(20));
        insert("GENERAL", "COMMUNITY", NOW.plusSeconds(10), NOW.plusSeconds(20));
        insert("WELFARE", "COMMUNITY", NOW.minusSeconds(20), NOW.minusSeconds(10));
        insert("SAFETY", "SIMULATION", NOW.minusSeconds(10), NOW.plusSeconds(10));
        insert("SAFETY", "DEMO_FOUR", NOW.minusSeconds(10), NOW.plusSeconds(10));

        for (String query : List.of("", "?status=CLOSED", "?topic=SAFETY", "?status=OPEN&topic=TECHNOLOGY")) {
            JsonNode body = bodyOf(get("/proposals" + query), 200);
            JsonNode counts = body.get("counts");
            assertThat(counts.get("open").asInt() - before.get("open").asInt()).as(query).isEqualTo(3);
            assertThat(counts.get("scheduled").asInt() - before.get("scheduled").asInt()).as(query).isEqualTo(2);
            assertThat(counts.get("closed").asInt() - before.get("closed").asInt()).as(query).isEqualTo(1);
            assertThat(counts.get("total").asInt() - before.get("total").asInt()).as(query).isEqualTo(6);
            assertThat(body.get("serverTime").asText()).isEqualTo("2027-01-01T10:00:00Z");
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"SIMULATION", "DEMO_FOUR"})
    void otherScopesAreInvisible(String scope) throws Exception {
        long id = insert("SAFETY", scope, NOW.minusSeconds(10), NOW.plusSeconds(10));
        assertRejected(get("/proposals/" + id), 404, 9);
        assertThat(listedIds("", List.of(id))).isEmpty();
        assertThat(listedIds("?status=OPEN&topic=SAFETY&scope=" + scope, List.of(id))).isEmpty();
    }

    @Test
    void unknownIdIsNotFound() throws Exception {
        assertRejected(get("/proposals/999999999999999999"), 404, 9);
    }

    @ParameterizedTest
    @ValueSource(strings = {"abc", "0", "-1", "+1", "1.5", "1e3", "0x1", "%20", "%D9%A3", "null", "99999999999999999999",
            "999999999999999999999", "9223372036854775808", "1%27%20OR%201=1"})
    void malformedIdIsInvalid(String id) throws Exception {
        assertInvalid(get("/proposals/" + id));
    }

    /** java.net.http refuses to send such addresses, so this is a raw request. Tomcat rejects most of them itself. */
    @ParameterizedTest
    @ValueSource(strings = {"/proposals/1%5C", "/proposals/1%2F2", "/proposals/%zz", "/proposals/1%00",
            "/proposals?topic={a}", "/proposals?topic=|", "/proposals?topic=%zz", "/delegations/candidates?q=%zz", "/delegations/candidates?department=%",
            "/proposals?status=%",
            "/proposals?topic=%FF", "/proposals?topic=SAFETY%00"})
    void malformedAddressIsInvalidInTheSameForm(String address) throws Exception {
        try (Socket socket = new Socket("localhost", port)) {
            socket.setSoTimeout(5000);
            socket.getOutputStream().write(("GET " + address + " HTTP/1.1\r\nHost: localhost\r\nCookie: " + cookie
                    + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
            String response = new String(socket.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            assertThat(response).startsWith("HTTP/1.1 400").contains("Content-Type: application/json")
                    .containsPattern("\\{\"success\":false,\"errorCode\":3,\"message\":\"[\u05d0-\u05ea ]+\\.\"}")
                    .doesNotContainIgnoringCase("<html").doesNotContainIgnoringCase("tomcat")
                    .doesNotContainIgnoringCase("exception");
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"status=open", "status=", "status=DELETED", "status=HACK", "topic=general", "status=OPEN&status=CLOSED", "topic=safety",
            "topic=", "topic=OTHER", "topic=%D7%9B%D7%9C%D7%9C%D7%99", "status=OPEN&topic=x"})
    void unknownFilterIsInvalid(String query) throws Exception {
        assertInvalid(get("/proposals?" + query));
    }
}
