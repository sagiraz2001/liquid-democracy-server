package com.college.security;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.net.URLEncoder;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** Choosing, replacing and cancelling a delegate, the candidates, and who delegates to whom. */
class DelegationApiTest extends DelegationTestBase {

    @Test
    void aMemberWithoutDelegationsHasAnEmptyState() throws Exception {
        HttpResponse<String> response = get(member("דנה"), "/delegations/me");
        assertThat(bodyOf(response, 200)).isEqualTo(json.readTree("""
                {"success":true,"errorCode":null,"delegate":null,"outgoingChain":[],
                 "incoming":{"directCount":0,"totalDelegatedCount":0,"effectiveVotingPower":1,"directDelegators":[]},
                 "serverTime":"2027-01-01T10:00:00Z"}"""));
        assertThat(response.headers().firstValue("Cache-Control")).contains("no-store");
    }

    @Test
    void theStateShowsTheChainAndTheIncomingPower() throws Exception {
        Member noa = member("נועה", "מוצר ועיצוב");
        Member omer = member("עומר");
        Member yael = member("יעל", "מטה והנהלה");
        Member dan = member("דן", null);
        delegate(omer, yael);
        delegate(dan, yael);
        JsonNode noasState = delegate(noa, omer);

        assertThat(noasState.get("delegate")).isEqualTo(contact(omer));
        assertThat(noasState.get("outgoingChain")).isEqualTo(json.createArrayNode().add(contact(omer)).add(contact(yael)));
        assertThat(noasState.get("incoming").get("directCount").asInt()).isZero();
        assertThat(delegations(noa)).isEqualTo(noasState); // PUT returns the same as GET

        JsonNode incoming = delegations(yael).get("incoming");
        assertThat(incoming.get("directCount").asInt()).isEqualTo(2);
        assertThat(incoming.get("totalDelegatedCount").asInt()).isEqualTo(3);
        assertThat(incoming.get("effectiveVotingPower").asInt()).isEqualTo(4);
        assertThat(incoming.get("directDelegators")).isEqualTo(json.createArrayNode()
                .add(contact(dan).put("transitiveBehindCount", 0)).add(contact(omer).put("transitiveBehindCount", 1)));
        assertThat(delegations(yael).get("delegate").isNull()).isTrue();
        assertThat(delegations(omer).get("incoming").get("directDelegators"))
                .isEqualTo(json.createArrayNode().add(contact(noa).put("transitiveBehindCount", 0)));
    }

    @Test
    void choosingYourselfIsRefused() throws Exception {
        Member dana = member("דנה");
        assertRefused(choose(dana, dana.id()), 400, 15, SELF_MESSAGE);
        assertThat(storedDelegate(dana)).isNull();
    }

    @Test
    void aTwoMemberCycleIsRefusedAndThePreviousDelegateStays() throws Exception {
        Member a = member("אבי");
        Member b = member("בני");
        Member c = member("גדי");
        delegate(a, b);
        assertCycle(choose(b, a.id()), b, a, b);
        assertThat(storedDelegate(b)).isNull();
        delegate(b, c);
        assertCycle(choose(b, a.id()), b, a, b);
        assertThat(storedDelegate(b)).isEqualTo(c.id());
        assertThat(delegations(b).get("delegate")).isEqualTo(contact(c));
    }

    @Test
    void aLongCycleIsRefusedWithItsExactPath() throws Exception {
        Member a = member("אבי");
        Member b = member("בני", null);
        Member c = member("גדי");
        Member d = member("דוד");
        delegate(a, b);
        delegate(b, c);
        delegate(c, d);
        JsonNode cycle = bodyOf(choose(d, a.id()), 409).get("cyclePath");
        assertThat(names(cycle)).containsExactly("דוד", "אבי", "בני", "גדי", "דוד");
        assertThat(cycle.get(2).get("department").isNull()).isTrue();
        assertThat(names(bodyOf(choose(d, b.id()), 409).get("cyclePath"))).containsExactly("דוד", "בני", "גדי", "דוד");
        assertCycle(choose(d, c.id()), d, c, d);
        assertThat(List.of(storedDelegate(a), storedDelegate(b), storedDelegate(c))).containsExactly(b.id(), c.id(), d.id());
        assertThat(storedDelegate(d)).isNull();
    }

    @Test
    void aDelegateCanBeReplacedAndCancelled() throws Exception {
        Member a = member("אבי");
        Member b = member("בני");
        Member c = member("גדי");
        delegate(a, b);
        assertThat(jdbc.queryForObject("SELECT updated_at FROM delegations WHERE delegator_id = ?", Timestamp.class, a.id()))
                .isEqualTo(Timestamp.from(NOW));
        assertThat(delegations(b).get("incoming").get("directCount").asInt()).isEqualTo(1);

        assertThat(delegate(a, c).get("delegate")).isEqualTo(contact(c));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM delegations WHERE delegator_id = ?", Integer.class, a.id())).isEqualTo(1);
        assertThat(delegations(b).get("incoming").get("directCount").asInt()).isZero();
        assertThat(delegations(c).get("incoming").get("directCount").asInt()).isEqualTo(1);
        delegate(b, a); // Was a cycle before the change

        for (int i = 0; i < 2; i++) {
            JsonNode state = cancelDelegation(a);
            assertThat(state.get("success").asBoolean()).isTrue();
            assertThat(state.get("delegate").isNull()).isTrue();
            assertThat(state.get("incoming").get("directCount").asInt()).isEqualTo(1); // Only the own delegation is removed
            assertThat(storedDelegate(a)).isNull();
        }
        assertThat(delegations(c).get("incoming").get("directCount").asInt()).isZero();
    }

    @Test
    void choosingTheSameDelegateAgainChangesNothing() throws Exception {
        Member a = member("אבי");
        Member b = member("בני");
        JsonNode first = delegate(a, b);
        setClock(NOW.plusSeconds(5));
        assertThat(delegate(a, b).get("delegate")).isEqualTo(first.get("delegate"));
        assertThat(jdbc.queryForObject("SELECT updated_at FROM delegations WHERE delegator_id = ?", Timestamp.class, a.id()))
                .isEqualTo(Timestamp.from(NOW));
    }

    @Test
    void candidatesAreEveryoneElseWithTheirWarnings() throws Exception {
        String department = "מחלקה " + UUID.randomUUID();
        Member noa = member("נועה", department);
        Member omer = member("עומר", department);
        Member yael = member("יעל", department);
        Member twin1 = member("דניאל כהן", department);
        Member twin2 = member("דניאל כהן", department);
        member("מישהו אחר", "מחלקה אחרת");
        delegate(noa, omer);
        delegate(omer, yael);

        JsonNode all = candidates(omer, "");
        assertThat(all.properties()).extracting(Map.Entry::getKey).containsExactlyInAnyOrder("success", "errorCode",
                "candidates", "departments", "serverTime");
        assertThat(ids(all)).doesNotContain(omer.id()).contains(noa.id(), yael.id(), twin1.id(), twin2.id());
        assertThat(ids(all)).hasSize(jdbc.queryForObject("SELECT COUNT(*) FROM users WHERE scope = 'COMMUNITY'", Integer.class) - 1);
        List<String> departments = new ArrayList<>();
        all.get("departments").forEach(name -> departments.add(name.asText()));
        assertThat(departments).contains(department, "מחלקה אחרת").doesNotHaveDuplicates().isSorted();

        JsonNode own = candidates(omer, "?department=" + encode(department));
        assertThat(own.get("departments")).isEqualTo(all.get("departments")); // Not limited by the filter
        List<Member> twins = twin1.email().compareTo(twin2.email()) < 0 ? List.of(twin1, twin2) : List.of(twin2, twin1);
        assertThat(own.get("candidates")).isEqualTo(json.createArrayNode()
                .add(candidate(twins.get(0), false, false)).add(candidate(twins.get(1), false, false))
                .add(candidate(yael, true, false)).add(candidate(noa, false, true)));

        // For Yael, both the direct and the indirect delegator would close a cycle.
        Map<Long, Boolean> risks = new HashMap<>();
        candidates(yael, "").get("candidates").forEach(c -> risks.put(c.get("id").asLong(), c.get("wouldCreateCycle").asBoolean()));
        assertThat(risks).containsEntry(noa.id(), true).containsEntry(omer.id(), true).containsEntry(twin1.id(), false);
        assertThat(candidates(noa, "").get("candidates")).noneMatch(c -> c.get("wouldCreateCycle").asBoolean());
    }

    @Test
    void candidatesCanBeSearchedByNameDepartmentAndEmail() throws Exception {
        String unique = UUID.randomUUID().toString();
        Member caller = member("מחפש " + unique);
        Member byName = member("Ada " + unique + "%_", "הנדסה");
        Member byDepartment = member("רון", "dep" + unique);
        for (String query : List.of(unique, unique.toUpperCase(), "  " + unique + "  ")) {
            assertThat(ids(candidates(caller, "?q=" + encode(query)))).containsExactly(byName.id(), byDepartment.id());
        }
        assertThat(ids(candidates(caller, "?q=" + encode("ADA " + unique)))).containsExactly(byName.id());
        assertThat(ids(candidates(caller, "?q=" + encode(byDepartment.email().substring(3, 30))))).containsExactly(byDepartment.id());
        assertThat(ids(candidates(caller, "?q=" + encode(unique + "%_")))).containsExactly(byName.id()); // No wildcards
        assertThat(ids(candidates(caller, "?q=" + encode(unique) + "&department=" + encode("dep" + unique)))).containsExactly(byDepartment.id());
        assertThat(ids(candidates(caller, "?q=" + encode("לא קיים " + unique)))).isEmpty();
        assertThat(ids(candidates(caller, "?q=&department="))).hasSameSizeAs(ids(candidates(caller, "")));
    }

    @Test
    void invalidSearchesAreInvalid() throws Exception {
        for (String query : List.of("?q=" + "a".repeat(256), "?department=" + "a".repeat(256))) {
            assertInvalid(get("/delegations/candidates" + query));
        }
        assertThat(candidates(member("דנה"), "?q=" + "a".repeat(255)).get("candidates")).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"SIMULATION", "DEMO_FOUR"})
    void otherScopesAreCompletelySeparate(String scope) throws Exception {
        Member a = member("אבי");
        Member outsider = member("זר");
        Member linked = member("קודם");
        delegate(linked, outsider); // Before the move, to leave a delegation that crosses the border
        jdbc.update("UPDATE users SET scope = ? WHERE id = ?", scope, outsider.id());

        assertThat(ids(candidates(a, ""))).doesNotContain(outsider.id());
        assertRefused(choose(a, outsider.id()), 404, 17, UNKNOWN_DELEGATE_MESSAGE);
        assertThat(storedDelegate(a)).isNull();
        assertThat(delegations(linked).get("delegate").isNull()).isTrue();
        long id = openProposal();
        assertThat(describe(proposalAs(linked, id).get("myVote"))).isEqualTo("NOT_COUNTED: קודם YOU");
        cancelDelegation(linked); // Also removes the old row
        assertThat(storedDelegate(linked)).isNull();

        for (HttpResponse<String> response : List.of(get(outsider, "/delegations/me"), get(outsider, "/delegations/candidates"),
                get(outsider, "/delegations/stream"), choose(outsider, a.id()), removeDelegate(outsider))) {
            assertRejected(response, 404, 9);
        }
    }

    @Test
    void anUnknownDelegateIsNotFound() throws Exception {
        assertRefused(choose(member("דנה"), 999_999_999_999_999_999L), 404, 17, UNKNOWN_DELEGATE_MESSAGE);
    }

    @ParameterizedTest
    @ValueSource(strings = {"{\"delegateId\":\"abc\"}", "{\"delegateId\":\"1\"}", "{\"delegateId\":-1}", "{\"delegateId\":0}",
            "{\"delegateId\":1.5}", "{\"delegateId\":1e3}", "{\"delegateId\":null}", "{\"delegateId\":true}", "{\"delegateId\":[1]}",
            "{\"delegateId\":{}}", "{\"delegateId\":9223372036854775808}", "{}", "{\"id\":1}", "", "null", "[]", "1", "{",
            "{\"delegateId\":1", "{'delegateId':1}"})
    void invalidDelegateOrBodyIsInvalid(String body) throws Exception {
        Member dana = member("דנה");
        assertInvalid(putDelegate(dana.cookie(), body));
        assertThat(storedDelegate(dana)).isNull();
    }

    @Test
    void otherMethodsAndContentTypesAreRefused() throws Exception {
        for (String method : List.of("POST", "PATCH")) {
            assertRejected(send(request("/delegations/me").header("Cookie", cookie).header("Content-Type", "application/json")
                    .method(method, HttpRequest.BodyPublishers.ofString("{\"delegateId\":1}"))), 405, 3);
        }
        assertRejected(send(request("/delegations/me").header("Cookie", cookie).header("Content-Type", "text/plain")
                .PUT(HttpRequest.BodyPublishers.ofString("{\"delegateId\":1}"))), 415, 3);
        assertRejected(get("/delegations/" + member("דנה").id()), 404, 9); // No path leads to another member
    }

    private JsonNode candidates(Member caller, String query) throws Exception {
        JsonNode body = bodyOf(get(caller, "/delegations/candidates" + query), 200);
        assertThat(new HashSet<>(ids(body))).hasSameSizeAs(ids(body));
        return body;
    }

    private static List<Long> ids(JsonNode body) {
        List<Long> ids = new ArrayList<>();
        body.get("candidates").forEach(candidate -> ids.add(candidate.get("id").asLong()));
        return ids;
    }

    /** Parsed again, so that numbers have the same type as in a parsed response. */
    private ObjectNode contact(Member member) throws Exception {
        return (ObjectNode) json.readTree(json.createObjectNode().put("id", member.id()).put("fullName", member.name())
                .put("department", member.department()).put("email", member.email()).toString());
    }

    private JsonNode candidate(Member member, boolean isCurrentDelegate, boolean wouldCreateCycle) throws Exception {
        return contact(member).put("isCurrentDelegate", isCurrentDelegate).put("wouldCreateCycle", wouldCreateCycle);
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }
}
