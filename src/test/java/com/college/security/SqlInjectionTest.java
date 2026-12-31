package com.college.security;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.Test;

import java.net.http.HttpResponse;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class SqlInjectionTest extends SecurityTestBase {

    private static final String TAUTOLOGY = "' OR '1'='1";
    private static final String TAUTOLOGY_HASH = "' OR 1=1#";
    private static final String COMMENT = "admin'--";
    private static final String UNION = "' UNION SELECT id, email, password_hash FROM users--";
    private static final String STACKED = "'; DROP TABLE users;--";
    private static final String STACKED_CASCADE = "x'); DROP TABLE tokens CASCADE;--";
    private static final String BOOLEAN_BLIND = "' AND (SELECT COUNT(*) FROM users) > 0--";
    private static final String TIME_BLIND = "'||(SELECT pg_sleep(5))||'";
    private static final String TIME_BLIND_STACKED = "'; SELECT pg_sleep(5);--";
    private static final String ERROR_BASED = "' AND 1=CAST((SELECT version()) AS int)--";
    private static final String URL_ENCODED = "%27%20OR%20%271%27%3D%271";
    private static final String DOUBLE_ENCODED = "%2527%2520OR%25201%253D1--";
    private static final String FULL_WIDTH_QUOTE = "＇ OR ＇1＇=＇1";
    private static final String MODIFIER_QUOTE = "ʼ OR 1=1--";
    private static final String BACKSLASH = "\\'; SELECT 1;--";
    private static final String DOLLAR_QUOTE = "$$; DROP TABLE users;$$";

    private final String victim = newEmail();
    private String victimCookie;

    @BeforeEach
    void registerVictim() throws Exception {
        victimCookie = registeredCookie(victim);
    }

    @ParameterizedTest
    @ValueSource(strings = {TAUTOLOGY, TAUTOLOGY_HASH, COMMENT, UNION, STACKED, STACKED_CASCADE, BOOLEAN_BLIND,
            TIME_BLIND, TIME_BLIND_STACKED, ERROR_BASED, URL_ENCODED, DOUBLE_ENCODED, FULL_WIDTH_QUOTE,
            MODIFIER_QUOTE, BACKSLASH, DOLLAR_QUOTE})
    void payloadIsNeverExecuted(String payload) throws Exception {
        long start = System.nanoTime();

        // email: the payload alone, and after the address of a real user
        assertRejected(login(payload, PASSWORD), 400, 3);
        assertRejected(login(victim + payload, PASSWORD), 400, 3);
        // Some payloads are legal before the @, for example admin'--@airflow.co.il. They are plain data.
        HttpResponse<String> byEmail = register(payload + TEST_DOMAIN, PASSWORD);
        if (byEmail.statusCode() == 200) {
            assertThat(userIn(byEmail).get("email").asText()).isEqualTo(payload.toLowerCase() + TEST_DOMAIN);
        } else {
            assertRejected(byEmail, 400, 3);
        }

        // password: a wrong password, or invalid input when it is not ASCII
        HttpResponse<String> byPassword = login(victim, payload);
        boolean isAscii = payload.chars().allMatch(c -> c < 128);
        assertRejected(byPassword, isAscii ? 401 : 400, isAscii ? 5 : 3);

        // cookie: both raw and as the value of the session cookie of a real user
        assertRejected(me("session_token=" + asciiOnly(payload)), 401, 8);
        assertRejected(me(victimCookie + asciiOnly(payload).replace(";", "")), 401, 8);
        assertThat(logout("session_token=" + asciiOnly(payload)).statusCode()).isEqualTo(200);

        // fullName and department: legal text, stored literally
        String email = newEmail();
        Map<String, Object> body = registration(email, PASSWORD);
        body.put("fullName", payload);
        body.put("department", payload);
        assertThat(userIn(postJson("/auth/register", body)).get("fullName").asText()).isEqualTo(payload);
        assertThat(jdbc.queryForMap("SELECT full_name, department FROM users WHERE email = ?", email))
                .containsEntry("full_name", payload).containsEntry("department", payload);

        // Several requests together are faster than one pg_sleep(5).
        assertThat((System.nanoTime() - start) / 1_000_000).as("milliseconds").isLessThan(4500);

        // The tables and the victim are intact: another logout did not revoke this session.
        assertThat(userIn(me(victimCookie)).get("email").asText()).isEqualTo(victim);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM tokens", Integer.class)).isPositive();
    }

    @Test
    void validEmailWithAnApostropheIsData() throws Exception {
        String email = "o'neil-" + newEmail();
        assertThat(userIn(register(email, PASSWORD)).get("email").asText()).isEqualTo(email);
        assertThat(login(email, PASSWORD).statusCode()).isEqualTo(200);
    }

    private static String asciiOnly(String text) {
        return text.replaceAll("[^\\x20-\\x7E]", "'"); // HTTP headers are ASCII
    }
}
