package com.college.security;

import com.fasterxml.jackson.databind.JsonNode;

import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/** Members with names who choose delegates and vote over real HTTP. */
abstract class DelegationTestBase extends VoteTestBase {

    static final String SELF_MESSAGE = "לא ניתן לבחור בעצמך כנציג";
    static final String CYCLE_MESSAGE = "בחירה זו יוצרת מעגל האצלה ולכן אינה אפשרית";
    static final String UNKNOWN_DELEGATE_MESSAGE = "העובד שנבחר לא נמצא בקהילת AirFlow";
    static final String DELEGATION_LIMIT_MESSAGE = "בוצעו יותר מדי שינויי נציג בדקה האחרונה, נסו שוב בעוד רגע";

    record Member(long id, String name, String department, String email, String cookie) {
    }

    Member member(String name) throws Exception {
        return member(name, "הנדסה");
    }

    Member member(String name, String department) throws Exception {
        String address = newEmail();
        Map<String, Object> body = registration(address, PASSWORD);
        body.put("fullName", name);
        body.put("department", department);
        HttpResponse<String> response = postJson("/auth/register", body);
        return new Member(userIn(response).get("id").asLong(), name, department, address, cookieOf(response));
    }

    HttpResponse<String> choose(Member member, Object delegateId) throws Exception {
        return putDelegate(member.cookie(), "{\"delegateId\":" + delegateId + "}");
    }

    HttpRequest.Builder delegateRequest(String cookie, String body) {
        return request("/delegations/me").header("Cookie", cookie).header("Content-Type", "application/json")
                .PUT(HttpRequest.BodyPublishers.ofString(body));
    }

    HttpResponse<String> putDelegate(String cookie, String body) throws Exception {
        return send(delegateRequest(cookie, body));
    }

    HttpResponse<String> removeDelegate(Member member) throws Exception {
        return send(request("/delegations/me").header("Cookie", member.cookie()).DELETE());
    }

    /** Must succeed. Returns the member's new state. */
    JsonNode delegate(Member from, Member to) throws Exception {
        return bodyOf(choose(from, to.id()), 200);
    }

    JsonNode cancelDelegation(Member member) throws Exception {
        return bodyOf(removeDelegate(member), 200);
    }

    HttpResponse<String> get(Member member, String path) throws Exception {
        return send(request(path).header("Cookie", member.cookie()).GET());
    }

    JsonNode delegations(Member member) throws Exception {
        return bodyOf(get(member, "/delegations/me"), 200);
    }

    JsonNode voteAs(Member member, long proposalId, String choice) throws Exception {
        return bodyOf(vote(member.cookie(), "/proposals/" + proposalId + "/vote", choice), 200);
    }

    JsonNode cancelVoteAs(Member member, long proposalId) throws Exception {
        return bodyOf(cancelVote(member.cookie(), "/proposals/" + proposalId + "/vote"), 200);
    }

    JsonNode proposalAs(Member member, long proposalId) throws Exception {
        return bodyOf(get(member, "/proposals/" + proposalId), 200).get("proposal");
    }

    Long storedDelegate(Member member) {
        return jdbc.queryForList("SELECT delegate_id FROM delegations WHERE delegator_id = ?", Long.class, member.id())
                .stream().findFirst().orElse(null);
    }

    int storedResolutions(long proposalId) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM proposal_vote_resolutions WHERE proposal_id = ?",
                Integer.class, proposalId);
    }

    /** forDirect/forTotal/againstDirect/againstTotal; the rest of the community is not counted. */
    static void assertTotals(JsonNode tally, String expected, int eligible) {
        assertInvariant(tally);
        assertThat(tally.get("forDirect") + "/" + tally.get("forTotal") + "/" + tally.get("againstDirect") + "/"
                + tally.get("againstTotal")).isEqualTo(expected);
        assertThat(tally.get("eligibleVoters").asInt()).isEqualTo(eligible);
    }

    /** For example "VOTED_DELEGATED AGAINST: נועה YOU, עומר DECIDED AGAINST, יעל BYPASSED". */
    static String describe(JsonNode myVote) {
        List<String> steps = new ArrayList<>();
        for (JsonNode step : myVote.get("path")) {
            assertThat(step.properties()).extracting(Map.Entry::getKey)
                    .containsExactly("userId", "fullName", "department", "role", "choice");
            steps.add(step.get("fullName").asText() + " " + step.get("role").asText() + choiceOf(step));
        }
        return myVote.get("status").asText() + choiceOf(myVote) + ": " + String.join(", ", steps);
    }

    private static String choiceOf(JsonNode node) {
        return node.get("choice").isNull() ? "" : " " + node.get("choice").asText();
    }

    static List<String> names(JsonNode members) {
        List<String> names = new ArrayList<>();
        members.forEach(member -> names.add(member.get("fullName").asText()));
        return names;
    }

    /** The refusal names the cycle: everybody on it, in order, without email addresses. */
    void assertCycle(HttpResponse<String> response, Member... cycle) throws Exception {
        JsonNode body = bodyOf(response, 409);
        assertThat(body.properties()).extracting(Map.Entry::getKey)
                .containsExactlyInAnyOrder("success", "errorCode", "message", "cyclePath");
        assertThat(body.get("success").asBoolean()).isFalse();
        assertThat(body.get("errorCode").asInt()).isEqualTo(16);
        assertThat(body.get("message").asText()).isEqualTo(CYCLE_MESSAGE);
        String expected = java.util.Arrays.stream(cycle).map(member -> "{\"id\":" + member.id() + ",\"fullName\":\""
                + member.name() + "\",\"department\":\"" + member.department() + "\"}").collect(Collectors.joining(",", "[", "]"));
        assertThat(body.get("cyclePath").toString()).isEqualTo(expected);
    }

    void assertDelegationLimited(HttpResponse<String> response) {
        assertRefused(response, 429, 18, DELEGATION_LIMIT_MESSAGE);
    }
}
