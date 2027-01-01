package com.college.security;

import com.college.Main;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.servlet.context.ServletWebServerApplicationContext;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The mandatory scenario of the assignment over real HTTP. Only Danny, Noa, Omer and Yael are eligible: everything
 * happens in 2001, before any other member of this database registered.
 */
class FourMemberScenarioTest extends DelegationTestBase {

    private static final Instant START = Instant.parse("2001-01-01T10:00:00Z");
    private static final Instant CLOSE = START.plusSeconds(3600);

    private long id;

    @Test
    void theFullScenarioIncludingTheCloseAndAServerRestart() throws Exception {
        setClock(START);
        Member danny = member("דני", "תחזוקה");
        Member noa = member("נועה", "מוצר ועיצוב");
        Member omer = member("עומר", "הנדסה");
        Member yael = member("יעל", "מטה והנהלה");
        cookie = danny.cookie();
        email = danny.email();
        Map<String, Object> proposal = proposalWith("title", "הוספת הסעה לקמפוס");
        proposal.put("openNow", true);
        proposal.put("closesAt", CLOSE.toString());
        id = published(proposal).get("id").asLong();

        delegate(noa, omer);
        delegate(omer, yael);
        assertCycle(choose(yael, noa.id()), yael, noa, omer, yael);
        assertThat(storedDelegate(yael)).isNull();
        assertTally("0/0/0/0", 4, danny, noa, omer, yael);

        voteAs(danny, id, AGAINST);
        assertTally("0/0/1/1", 3, danny, noa, omer, yael);
        assertThat(path(noa)).isEqualTo("NOT_COUNTED: נועה YOU, עומר NOT_VOTED, יעל NOT_VOTED");

        voteAs(yael, id, FOR);
        assertTally("1/3/1/1", 0, danny, noa, omer, yael);
        assertThat(path(noa)).isEqualTo("VOTED_DELEGATED FOR: נועה YOU, עומר FORWARDED, יעל DECIDED FOR");

        voteAs(omer, id, AGAINST);
        assertTally("1/1/2/3", 0, danny, noa, omer, yael);
        assertThat(path(noa)).isEqualTo("VOTED_DELEGATED AGAINST: נועה YOU, עומר DECIDED AGAINST, יעל BYPASSED");

        voteAs(noa, id, FOR);
        assertTally("2/2/2/2", 0, danny, noa, omer, yael);
        assertThat(path(noa)).isEqualTo("VOTED_DIRECT FOR: נועה YOU FOR, עומר BYPASSED, יעל BYPASSED");

        cancelVoteAs(noa, id);
        assertTally("1/1/2/3", 0, danny, noa, omer, yael);

        setClock(CLOSE); // Nobody reads the result now: the delegation change below comes first
        assertThat(cancelDelegation(noa).get("delegate").isNull()).isTrue();
        assertEnded(vote(yael.cookie(), "/proposals/" + id + "/vote", AGAINST));
        assertFinal(danny, noa, omer, yael);
        JsonNode noasFinalVote = proposalAs(noa, id).get("myVote");

        int testServerPort = port;
        try (var restarted = (ServletWebServerApplicationContext) new SpringApplicationBuilder(Main.class)
                .profiles("test").run("--server.port=0")) {
            port = restarted.getWebServer().getPort();
            assertFinal(danny, noa, omer, yael);
            assertThat(proposalAs(noa, id).get("myVote")).isEqualTo(noasFinalVote);
            assertThat(delegations(noa).get("delegate").isNull()).isTrue();
            assertThat(delegations(omer).get("delegate").get("id").asLong()).isEqualTo(yael.id());
        } finally {
            port = testServerPort;
        }
    }

    private void assertFinal(Member... members) throws Exception {
        for (Member member : members) {
            JsonNode tally = proposalAs(member, id).get("tally");
            assertTotals(tally, "1/1/2/3", 4);
            assertThat(tally.get("isFinal").asBoolean()).isTrue();
        }
        assertThat(path(members[1])).isEqualTo("VOTED_DELEGATED AGAINST: נועה YOU, עומר DECIDED AGAINST, יעל BYPASSED");
        assertThat(storedResolutions(id)).isEqualTo(4);
    }

    /** Everybody sees the same result, in the list and on the page of the proposal. */
    private void assertTally(String expected, int notCounted, Member... members) throws Exception {
        for (Member member : List.of(members)) {
            JsonNode proposal = proposalAs(member, id);
            assertTotals(proposal.get("tally"), expected, 4);
            assertThat(proposal.get("tally").get("notCounted").asInt()).isEqualTo(notCounted);
            for (JsonNode card : bodyOf(get(member, "/proposals"), 200).get("proposals")) {
                if (card.get("id").asLong() == id) {
                    assertThat(card).isEqualTo(proposal);
                }
            }
        }
    }

    private String path(Member member) throws Exception {
        return describe(proposalAs(member, id).get("myVote"));
    }
}
