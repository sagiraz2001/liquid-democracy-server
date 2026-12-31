package com.college.security;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class ProposalValidationTest extends ProposalTestBase {

    private static final String ZERO_WIDTH = "\u200B";
    private static final String RTL_OVERRIDE = "\u202E";

    @ParameterizedTest
    @CsvSource({"title,4,false", "title,5,true", "title,120,true", "title,121,false",
            "description,9,false", "description,10,true", "description,2000,true", "description,2001,false"})
    void lengthLimitsAreInclusive(String field, int length, boolean valid) throws Exception {
        // Spaces around the text are not counted.
        var response = publish(proposalWith(field, "  " + "א".repeat(length) + "  "));
        if (valid) {
            assertThat(bodyOf(response, 201).get("proposal").get(field).asText()).isEqualTo("א".repeat(length));
        } else {
            assertInvalid(response);
            assertThat(ownProposals()).isZero();
        }
    }

    @Test
    void longestEscapedTextStillFitsInTheBodyLimit() throws Exception {
        String body = json.writeValueAsString(proposal()).replace(DESCRIPTION, "\\u05d0".repeat(2000))
                .replace(TITLE, "\\u05d0".repeat(120));
        assertThat(publishRaw(body).statusCode()).isEqualTo(201);
    }

    @ParameterizedTest
    @ValueSource(strings = {"title", "description", "topic", "opensAt", "closesAt"})
    void requiredFieldsCannotBeMissingNullOrBlank(String field) throws Exception {
        Map<String, Object> missing = proposal();
        missing.remove(field);
        assertInvalid(publish(missing));
        assertInvalid(publish(proposalWith(field, null)));
        assertInvalid(publish(proposalWith(field, "")));
        assertInvalid(publish(proposalWith(field, "            ")));
        assertInvalid(publish(proposalWith(field, "   ab   ")));
        assertThat(ownProposals()).isZero();
    }

    @Test
    void invisibleCharactersAreRemovedAndNotCounted() throws Exception {
        JsonNode proposal = published(Map.of("title", RTL_OVERRIDE + "הצעה" + ZERO_WIDTH + " חדשה",
                "description", "שורה\u00A0ראשונה\r\nשורה שנייה\u2066", "topic", "GENERAL", "openNow", true,
                "closesAt", NOW.plusSeconds(3600).toString()));
        assertThat(proposal.get("title").asText()).isEqualTo("הצעה חדשה");
        assertThat(proposal.get("description").asText()).isEqualTo("שורה ראשונה\nשורה שנייה");

        assertInvalid(publish(proposalWith("title", "אבגד" + ZERO_WIDTH.repeat(10))));
        assertInvalid(publish(proposalWith("description", ZERO_WIDTH.repeat(20))));
    }

    /** Not all invisible characters are "format" characters: some are letters, symbols, spaces or marks. */
    @ParameterizedTest
    @ValueSource(strings = {"\u200B", "\u00A0", "\u3000", "\u3164", "\u115F", "\u1160", "\uFFA0", "\u2800", "\u034F",
            "\uFE0F", "\u2028", "\u2029", "\u00AD", "\uFEFF"})
    void textThatLooksEmptyIsInvalid(String invisible) throws Exception {
        assertInvalid(publish(proposalWith("title", invisible.repeat(30))));
        assertInvalid(publish(proposalWith("description", invisible.repeat(30))));
        assertInvalid(publish(proposalWith("title", "א" + invisible.repeat(30))));
    }

    @ParameterizedTest
    @ValueSource(strings = {"\\u0000", "\\u0007", "\\u001b", "\\u0085", "\\ud800", "\\udc00"})
    void controlAndBrokenCharactersAreInvalid(String escaped) throws Exception {
        String body = json.writeValueAsString(proposal());
        assertInvalid(publishRaw(body.replace(TITLE, "כותרת" + escaped + "תקינה")));
        assertInvalid(publishRaw(body.replace(DESCRIPTION, "תיאור ארוך" + escaped + "תקין")));
    }

    @Test
    void aTitleHasOneLine() throws Exception {
        assertInvalid(publish(proposalWith("title", "שורה ראשונה\nשורה שנייה")));
    }

    @ParameterizedTest
    @ValueSource(strings = {"safety", "SAFETY ", "OTHER", "כללי", "0", "SAFETY,GENERAL"})
    void topicMustMatchExactly(String topic) throws Exception {
        assertInvalid(publish(proposalWith("topic", topic)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"COMPENSATION", "WELFARE", "OPERATIONS", "SAFETY", "TECHNOLOGY", "GENERAL"})
    void everyTopicIsAccepted(String topic) throws Exception {
        JsonNode proposal = published(proposalWith("topic", topic));
        assertThat(proposal.get("topic").asText()).isEqualTo(topic);
        assertThat(bodyOf(get("/proposals?topic=" + topic), 200).get("proposals")).contains(proposal)
                .allMatch(listed -> listed.get("topic").asText().equals(topic));
    }

    /** Milliseconds from the server's time. An opening up to 60 seconds ago is a clock difference and means "now". */
    @ParameterizedTest
    @CsvSource({"-61000,3600000,false,", "-60001,3600000,false,", "-30000,3600000,true,OPEN", "-60000,3600000,true,OPEN", "-1,3600000,true,OPEN", "0,3600000,true,OPEN",
            "1,3600000,true,SCHEDULED",
            "-60000,59999,false,", "-60000,60000,true,OPEN",       // The minute is counted from now
            "3600000,3600000,false,", "3600000,3599999,false,", "3600000,3659000,false,", "3600000,3659999,false,", "3600000,3660000,true,SCHEDULED",
            "3600000,31539600000,true,SCHEDULED", "3600000,31539600001,false,", // 365 days
            "3600000,31539601000,false,"})
    void openingAndClosingTimes(long opensIn, long closesIn, boolean valid, String status) throws Exception {
        Map<String, Object> body = proposalWith("opensAt", NOW.plusMillis(opensIn).toString());
        body.put("closesAt", NOW.plusMillis(closesIn).toString());
        var response = publish(body);
        if (!valid) {
            assertInvalid(response);
            assertThat(ownProposals()).isZero();
            return;
        }
        JsonNode proposal = bodyOf(response, 201).get("proposal");
        assertThat(proposal.get("status").asText()).isEqualTo(status);
        assertThat(proposal.get("opensAt").asText()).isEqualTo(NOW.plusMillis(Math.max(opensIn, 0)).toString());
        assertThat(proposal.get("closesAt").asText()).isEqualTo(NOW.plusMillis(closesIn).toString());
    }

    @ParameterizedTest
    @CsvSource({"59999,false", "60000,true", "31536000000,true", "31536000001,false", "-1,false"})
    void closingTimeOfAnImmediateProposal(long closesIn, boolean valid) throws Exception {
        Map<String, Object> body = proposalWith("openNow", true);
        body.put("closesAt", NOW.plusMillis(closesIn).toString());
        assertThat(publish(body).statusCode()).isEqualTo(valid ? 201 : 400);
    }

    @ParameterizedTest
    @ValueSource(strings = {"tomorrow", "2027-01-01", "2027-01-01T11:00:00", "2027-02-30T11:00:00Z", "2027-01-01 11:00:00Z",
            "01/01/2027 11:00", "1798801200", "2027-01-01T25:00:00Z", "+10000-01-01T00:00:00Z",
            "+999999999-12-31T23:59:59Z", "-999999999-01-01T00:00:00Z"})
    void malformedOrAbsurdTimesAreInvalid(String time) throws Exception {
        assertInvalid(publish(proposalWith("opensAt", time)));
        assertInvalid(publish(proposalWith("closesAt", time)));
        Map<String, Object> bothFar = proposalWith("opensAt", time);
        bothFar.put("closesAt", time);
        assertInvalid(publish(bothFar));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "null", "[]", "{", "\"text\"", "{\"title\":", "{\"title\":{}}", "{\"title\":[\"a\"]}",
            "{\"openNow\":\"maybe\"}", "not json", "{'title':1}", "{\"opensAt\":{\"$gt\":0}}"})
    void malformedJsonIsInvalid(String body) throws Exception {
        assertInvalid(publishRaw(body));
    }

    @Test
    void numericTimestampsAreInvalid() throws Exception {
        assertInvalid(publish(proposalWith("closesAt", NOW.plusSeconds(7200).toEpochMilli())));
    }

    @Test
    void invalidInputIsExplainedInHebrew() throws Exception {
        JsonNode body = bodyOf(publish(proposalWith("title", "אב")), 400);
        assertThat(body.get("message").asText()).isEqualTo("הכותרת חייבת להכיל 5 עד 120 תווים.");
    }
}
