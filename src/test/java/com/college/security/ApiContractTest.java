package com.college.security;

import com.college.models.ProposalStatus;
import com.college.models.ProposalTopic;
import com.college.utils.ErrorCodes;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import java.lang.reflect.Field;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/** The client is built from docs/api-contract.md, so the document is compared with the running server. */
class ApiContractTest extends VoteTestBase {

    private static final List<String> HEBREW_TOPICS = List.of("תנאי עבודה ושכר", "רווחה ואירועי חברה",
            "תפעול וטיסות", "בטיחות ונהלים", "טכנולוגיה ומערכות", "כללי");

    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    private RequestMappingHandlerMapping mappings;

    @Test
    void bothDocumentsListExactlyTheTopicsOfTheCode() throws Exception {
        String section = proposalsSection();
        List<MatchResult> rows = Pattern.compile("(?m)^\\| `([A-Z]+)` \\| ([\\u05d0-\\u05ea ]+) \\|$")
                .matcher(section).results().toList();
        assertThat(rows).extracting(row -> row.group(1)).containsExactlyElementsOf(names(ProposalTopic.values()));
        assertThat(rows).extracting(row -> row.group(2)).isEqualTo(HEBREW_TOPICS);

        String context = read("PROJECT_CONTEXT.md");
        assertThat(context.lines().filter(line -> line.startsWith("**Proposal topics**")).toList())
                .singleElement().asString().endsWith(": " + String.join(" · ", HEBREW_TOPICS));
        assertThat(context).doesNotContain("משמרות ומנוחה"); // The earlier list of five topics
    }

    @Test
    void documentedStatusesAreTheStatusesOfTheCode() throws Exception {
        assertThat(Pattern.compile("(?m)^\\| `([A-Z]+)` \\| `[^`]*now[^`]*` \\|$").matcher(proposalsSection()).results()
                .map(row -> row.group(1))).containsExactlyElementsOf(names(ProposalStatus.values()));
    }

    @Test
    void documentedJsonHasExactlyTheFieldsOfTheRealResponses() throws Exception {
        List<JsonNode> examples = jsonExamples(proposalsSection());
        assertThat(examples).hasSize(4);
        JsonNode documentedError = examples.get(0);
        JsonNode documentedProposal = examples.get(1);
        JsonNode documentedList = examples.get(2);
        JsonNode documentedRequest = examples.get(3);

        JsonNode created = bodyOf(publish(proposalLike(documentedRequest)), 201);
        assertThat(fields(created.get("proposal"))).isEqualTo(fields(documentedProposal));
        assertSameTallyAndVoteFields(created.get("proposal"), documentedProposal);
        assertThat(fields(created)).isEqualTo(fields(bodyOf(get("/proposals/" + created.get("proposal").get("id")), 200)))
                .containsExactly("errorCode", "proposal", "serverTime", "success");

        JsonNode list = bodyOf(get("/proposals"), 200);
        assertThat(fields(list)).isEqualTo(fields(documentedList));
        assertThat(fields(list.get("counts"))).isEqualTo(fields(documentedList.get("counts")));

        assertThat(bodyOf(publish(proposalWith("title", "אב")), 400)).isEqualTo(documentedError);
    }

    @Test
    void documentedMessagesAreTheRealOnes() throws Exception {
        String longAgo = NOW.minusSeconds(61).toString();
        List<HttpResponse<String>> responses = List.of(
                publish(proposalWith("title", "אב")), publish(proposalWith("title", "שורה\nשנייה")),
                publish(proposalWith("description", "אב")), publish(proposalWith("description", "תיאור ארוך\u0000מספיק")),
                publish(proposalWith("topic", "OTHER")), get("/proposals?status=OTHER"),
                publish(proposalWith("opensAt", null)), publish(proposalWith("opensAt", longAgo)),
                publish(proposalWith("closesAt", null)), publish(proposalWith("closesAt", NOW.toString())),
                publish(proposalWith("closesAt", "2029-01-01T00:00:00Z")), get("/proposals/abc"), publishRaw("{"));
        List<String> messages = new ArrayList<>();
        for (HttpResponse<String> response : responses) {
            messages.add(bodyOf(response, 400).get("message").asText());
        }
        assertThat(Pattern.compile("(?m)^\\| [^|]+ \\| ([\u05d0-\u05ea][^|`]*\\.) \\|$").matcher(proposalsSection())
                .results().map(row -> row.group(1))).containsExactlyElementsOf(messages);
    }

    @Test
    void documentedVoteAndEventHaveExactlyTheRealFields() throws Exception {
        List<JsonNode> examples = jsonExamples(votingSection());
        assertThat(examples).hasSize(3);
        long id = openProposal();
        JsonNode voted = bodyOf(vote(id, examples.get(0).toString()), 200); // The documented request is accepted
        assertThat(fields(voted)).isEqualTo(fields(examples.get(1)));
        assertSameTallyAndVoteFields(voted, examples.get(1));
        assertThat(voted.get("myVote")).isEqualTo(examples.get(1).get("myVote"));
        assertThat(fields(bodyOf(cancelVote(id), 200))).isEqualTo(fields(examples.get(1)));

        try (EventStream stream = new EventStream(http,
                request("/proposals/" + id + "/stream").header("Cookie", cookie).GET().build())) {
            JsonNode event = stream.nextTally();
            assertThat(fields(event)).isEqualTo(fields(examples.get(2)));
            assertThat(fields(event.get("tally"))).isEqualTo(fields(examples.get(2).get("tally")));
        }
        for (JsonNode example : examples.subList(1, 3)) {
            assertInvariant(example.get("tally"));
        }
    }

    /** Status, code and message of every row, in order. The limits (429) are checked in their own tests. */
    @Test
    void documentedVotingErrorsAreTheRealOnes() throws Exception {
        long open = openProposal();
        long scheduled = insert("SAFETY", "COMMUNITY", CLOSES, CLOSES.plusSeconds(60));
        long closed = insert("SAFETY", "COMMUNITY", NOW.minusSeconds(60), NOW);
        List<String> real = new ArrayList<>();
        for (HttpResponse<String> response : List.of(vote(open, "{}"), get("/proposals/abc/stream"), vote(open, "{"),
                vote(scheduled, FOR), vote(closed, FOR))) {
            JsonNode body = json.readTree(response.body());
            real.add(response.statusCode() + " " + body.get("errorCode") + " " + body.get("message").asText());
        }
        real.add("429 13 " + VoteLimitTest.LIMIT_MESSAGE);
        real.add("429 14 " + ProposalStreamTest.LIMIT_MESSAGE);
        assertThat(Pattern.compile("(?m)^\\| [^|]+ \\| (\\d{3}) \\| `(\\d+)` \\| ([\u05d0-\u05ea][^|`]*\\.) \\|$")
                .matcher(votingSection()).results()
                .map(row -> row.group(1) + " " + row.group(2) + " " + row.group(3))).containsExactlyElementsOf(real);
    }

    @Test
    void documentedErrorCodesAreTheCodesOfTheServer() throws Exception {
        Map<String, String> codes = new TreeMap<>();
        for (Field field : ErrorCodes.class.getFields()) {
            codes.put(field.getName(), String.valueOf(field.getInt(null)));
        }
        Map<String, String> documented = new TreeMap<>();
        Pattern.compile("(?m)^\\| `(\\d+)` \\| `(ERROR_CODE_[A-Z_]+)` \\|").matcher(read("docs/api-contract.md"))
                .results().forEach(row -> documented.put(row.group(2), row.group(1)));
        assertThat(documented).isEqualTo(codes);
        assertThat(codes.values()).doesNotHaveDuplicates();
    }

    @Test
    void documentedProposalEndpointsAreTheOnlyOnes() throws Exception {
        Set<String> real = new TreeSet<>();
        mappings.getHandlerMethods().keySet().forEach(mapping -> mapping.getPatternValues().stream()
                .filter(path -> path.startsWith("/proposals"))
                .forEach(path -> mapping.getMethodsCondition().getMethods()
                        .forEach(method -> real.add(method + " " + path))));
        assertThat(Pattern.compile("(?m)^\\| ([A-Z]+) \\| `(/proposals[^`]*)` \\|")
                .matcher(proposalsSection() + votingSection()).results().map(row -> row.group(1) + " " + row.group(2)))
                .containsExactlyInAnyOrderElementsOf(real);
    }

    /** The names and default values of the settings that the document mentions. */
    @Test
    void documentedLimitsAreTheRealDefaults() throws Exception {
        String settings = read("src/main/resources/application.properties");
        assertThat(settings).contains("${VOTES_PER_USER_PER_MINUTE:30}", "${VOTES_PER_IP_PER_MINUTE:120}",
                "${STREAMS_PER_USER:5}", "${STREAM_MAX_SECONDS:1800}", "heartbeat-ms=25000", "status-check-ms=2000");
        assertThat(votingSection()).contains("30 vote requests per minute for one user (`VOTES_PER_USER_PER_MINUTE`)",
                "120 for one IP address (`VOTES_PER_IP_PER_MINUTE`)", "5 open streams per user** (`STREAMS_PER_USER`)",
                "after 30 minutes (`STREAM_MAX_SECONDS`)", "every 25 seconds", "within about 2 seconds");
    }

    private static void assertSameTallyAndVoteFields(JsonNode real, JsonNode documented) {
        assertThat(fields(real.get("tally"))).isEqualTo(fields(documented.get("tally")));
        assertThat(fields(real.get("myVote"))).isEqualTo(fields(documented.get("myVote")));
    }

    private List<JsonNode> jsonExamples(String section) throws Exception {
        List<JsonNode> examples = new ArrayList<>();
        for (MatchResult block : Pattern.compile("(?s)```json\\n(.*?)```").matcher(section).results().toList()) {
            examples.add(json.readTree(block.group(1)));
        }
        return examples;
    }

    /** The documented request itself must be accepted. */
    private JsonNode proposalLike(JsonNode documentedRequest) {
        assertThat(fields(documentedRequest)).isEqualTo(new TreeSet<>(proposal().keySet()));
        return documentedRequest;
    }

    private static String proposalsSection() throws Exception {
        return section(5);
    }

    private static String votingSection() throws Exception {
        return section(6);
    }

    private static String section(int number) throws Exception {
        String contract = read("docs/api-contract.md");
        return contract.substring(contract.indexOf("\n## " + number + ". "), contract.indexOf("\n## " + (number + 1) + ". "));
    }

    private static String read(String file) throws Exception {
        return Files.readString(Path.of(file)).replace("\r\n", "\n");
    }

    private static List<String> names(Enum<?>[] values) {
        return Arrays.stream(values).map(Enum::name).toList();
    }

    private static Set<String> fields(JsonNode node) {
        Set<String> names = new TreeSet<>();
        node.fieldNames().forEachRemaining(names::add);
        return names;
    }
}
