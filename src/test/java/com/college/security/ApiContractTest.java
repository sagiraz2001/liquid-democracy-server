package com.college.security;

import com.college.models.ProposalStatus;
import com.college.models.ProposalTopic;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;

import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/** The client is built from docs/api-contract.md, so the document is compared with the running server. */
class ApiContractTest extends ProposalTestBase {

    private static final List<String> HEBREW_TOPICS = List.of("תנאי עבודה ושכר", "רווחה ואירועי חברה",
            "תפעול וטיסות", "בטיחות ונהלים", "טכנולוגיה ומערכות", "כללי");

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
        List<JsonNode> examples = new ArrayList<>();
        for (MatchResult block : Pattern.compile("(?s)```json\\n(.*?)```").matcher(proposalsSection()).results().toList()) {
            examples.add(json.readTree(block.group(1)));
        }
        assertThat(examples).hasSize(4);
        JsonNode documentedError = examples.get(0);
        JsonNode documentedProposal = examples.get(1);
        JsonNode documentedList = examples.get(2);
        JsonNode documentedRequest = examples.get(3);

        JsonNode created = bodyOf(publish(proposalLike(documentedRequest)), 201);
        assertThat(fields(created.get("proposal"))).isEqualTo(fields(documentedProposal));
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

    /** The documented request itself must be accepted. */
    private JsonNode proposalLike(JsonNode documentedRequest) {
        assertThat(fields(documentedRequest)).isEqualTo(new TreeSet<>(proposal().keySet()));
        return documentedRequest;
    }

    private static String proposalsSection() throws Exception {
        String contract = read("docs/api-contract.md");
        return contract.substring(contract.indexOf("\n## 5. "), contract.indexOf("\n## 6. "));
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
