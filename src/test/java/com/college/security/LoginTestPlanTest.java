package com.college.security;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.support.PropertiesLoaderUtils;

import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Map;
import java.util.Properties;
import java.util.TreeMap;

import static org.assertj.core.api.Assertions.assertThat;

/** Cases of the login test plan (BE-xx) that the other test classes do not already prove. */
@ExtendWith(OutputCaptureExtension.class)
class LoginTestPlanTest extends SecurityTestBase {

    @Test
    @DisplayName("BE-02, BE-03: email case and surrounding spaces lead to the same single account")
    void emailIsNormalized() throws Exception {
        String email = "sagi.raz-" + newEmail();
        long id = userIn(register(email, PASSWORD)).get("id").asLong();
        for (String typed : new String[]{email.toUpperCase(), email.replace("sagi.raz", "Sagi.Raz"),
                "  " + email + "  ", "\t" + email + "\n"}) {
            assertThat(userIn(login(typed, PASSWORD)).get("id").asLong()).isEqualTo(id);
            assertRejected(register(typed, PASSWORD), 409, 4);
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM users WHERE LOWER(TRIM(email)) = ?", Integer.class, email))
                .isEqualTo(1);
    }

    @Test
    @DisplayName("BE-04, BE-05, BE-06: every failed login has the same status, headers and body")
    void failedLoginsAreIdentical() throws Exception {
        String email = newEmail();
        register(email, PASSWORD);
        HttpResponse<String> wrongCase = login(email, "aIRfLOW!2026");
        HttpResponse<String> wrongPassword = login(email, "Wrong!2026");
        HttpResponse<String> unknownEmail = login(newEmail(), PASSWORD);
        assertRejected(wrongCase, 401, 5);
        for (HttpResponse<String> other : new HttpResponse[]{wrongPassword, unknownEmail}) {
            assertRejected(other, 401, 5);
            assertThat(headersWithoutDate(other)).isEqualTo(headersWithoutDate(wrongCase));
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"email\":\"\",\"password\":\"\"}", "{\"email\":null,\"password\":null}", "{\"email\":null}",
            "{\"password\":\"   \"}", "{\"password\":\"AirFlow!2026\"}", "{\"email\":\"dana@auth-test.invalid\"}",
            "{\"email\":\"dana@auth-test.invalid\",\"password\":null}",
            "{\"email\":\"dana@auth-test.invalid\",\"password\":\"   \"}",
            "{\"email\":\"   \",\"password\":\"AirFlow!2026\"}", "{\"Email\":\"dana@auth-test.invalid\"}"})
    @DisplayName("BE-08: empty, null, blank and missing fields")
    void incompleteBodies(String body) throws Exception {
        assertRejected(postRaw("/auth/login", "application/json", body), 400, 3);
        assertThat(postRaw("/auth/register", "application/json", body).statusCode()).isEqualTo(400);
    }

    @ParameterizedTest
    @ValueSource(strings = {"test..1@a.com", ".test@a.com", "test.@a.com", "test@-a.com", "test@a-.com",
            "test@a..com", "test@10.0.0.1", "test@a.c"})
    @DisplayName("BE-09: the server refuses every email format that the client refuses")
    void malformedEmails(String email) throws Exception {
        assertRejected(register(email, PASSWORD), 400, 3);
        assertRejected(login(email, PASSWORD), 400, 3);
        assertThat(userCount(email)).isZero();
    }

    @ParameterizedTest
    @ValueSource(ints = {256, 300, 10_000})
    @DisplayName("BE-09: over-long emails")
    void longEmails(int length) throws Exception {
        String email = "a".repeat(length - TEST_DOMAIN.length()) + TEST_DOMAIN;
        assertRejected(register(email, PASSWORD), 400, 3);
        assertRejected(login(email, PASSWORD), 400, 3);
    }

    @ParameterizedTest
    @CsvSource({"Abcdef!, 401", "Abcdef1!, 401", "airflow!1, 401", "AirFlow12, 401", "Air Flow!1, 401",
            "AirFlow!ש, 400", "אבגדהוזח, 400"})
    @DisplayName("BE-10: login with passwords that break the registration rules")
    void loginWithBoundaryPasswords(String password, int status) throws Exception {
        String email = newEmail();
        register(email, PASSWORD);
        assertRejected(login(email, password), status, status == 401 ? 5 : 3);
    }

    @Test
    @DisplayName("BE-16: logout always succeeds and clears the cookie")
    void logoutIsIdempotent() throws Exception {
        String email = newEmail();
        String revoked = registeredCookie(email);
        assertCleared(logout(revoked));
        assertThat(jdbc.queryForObject("SELECT revoked FROM tokens t JOIN users u ON u.id = t.user_id "
                + "WHERE u.email = ?", Boolean.class, email)).isTrue(); // BE-15
        assertCleared(logout(revoked));
        assertCleared(send(request("/auth/logout").POST(HttpRequest.BodyPublishers.noBody())));
        for (String cookie : new String[]{"session_token=", "session_token=junk", "session_token=%00%27", "session_token=%u0041", "session_token=%",
                "session_token=" + "A".repeat(5000)}) {
            assertCleared(logout(cookie));
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"%00", "%2e%2e%2f", "%22%3E%3Cscript%3E", "null", "undefined", "true", "0", "%u0041", "%", "%zz", "a=b=c"})
    @DisplayName("BE-18: encoded and meaningless cookie values")
    void junkCookies(String value) throws Exception {
        String cookie = "session_token=" + value;
        assertRejected(me(cookie), 401, 8);

        // A broken cookie must not keep its owner out.
        String email = newEmail();
        for (String path : new String[]{"/auth/register", "/auth/login"}) {
            HttpResponse<String> response = send(request(path).header("Cookie", cookie)
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(registration(email, PASSWORD)))));
            assertThat(me(cookieOf(response)).statusCode()).isEqualTo(200);
        }
    }

    @Test
    @DisplayName("BE-14: with no old cookie in the request, a login is a new device and the first one stays open")
    void loginFromAnotherDeviceKeepsTheFirstSession() throws Exception {
        String email = newEmail();
        String first = registeredCookie(email);
        String second = cookieOf(login(email, PASSWORD));
        assertThat(me(first).statusCode()).isEqualTo(200);
        assertThat(me(second).statusCode()).isEqualTo(200);
    }

    @Test
    @DisplayName("BE-20: a cookie planted before login is ignored")
    void sessionFixationOnLogin() throws Exception {
        String email = newEmail();
        register(email, PASSWORD);
        String planted = "session_token=" + "A".repeat(43);
        HttpResponse<String> response = send(request("/auth/login").header("Cookie", planted)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(registration(email, PASSWORD)))));
        assertThat(cookieOf(response)).isNotEqualTo(planted).matches("session_token=[A-Za-z0-9_-]{43}");
        assertRejected(me(planted), 401, 8);
        assertThat(me(cookieOf(response)).statusCode()).isEqualTo(200);
    }

    @ParameterizedTest
    @ValueSource(strings = {"\u200B", "\u202E", "\u0000", "\uFEFF", "\u2066"})
    @DisplayName("BE-25: invisible, direction and null characters in email and password")
    void deceptiveCharacters(String character, CapturedOutput output) throws Exception {
        String email = newEmail();
        register(email, PASSWORD);
        String deceptiveEmail = email.substring(0, 5) + character + email.substring(5);
        String deceptivePassword = "AirFlow" + character + "!2026";

        assertRejected(login(deceptiveEmail, PASSWORD), 400, 3);
        assertRejected(register(deceptiveEmail, PASSWORD), 400, 3);
        // The null character is ASCII, so at login it is simply a wrong password.
        boolean isAscii = character.charAt(0) < 128;
        assertRejected(login(email, deceptivePassword), isAscii ? 401 : 400, isAscii ? 5 : 3);
        String newUser = newEmail();
        assertThat(register(newUser, deceptivePassword).statusCode()).isEqualTo(400);
        assertThat(userCount(newUser)).isZero();
        assertThat(output.getAll()).doesNotContain(PASSWORD, deceptivePassword, "Exception");
    }

    @Test
    @DisplayName("BE-13, BE-19: default limits of a normal run")
    void defaultSettings() throws Exception {
        Properties defaults = PropertiesLoaderUtils.loadProperties(new ClassPathResource("application.properties"));
        assertThat(defaults).containsEntry("auth.rate-limit.login-per-minute", "${AUTH_LOGIN_PER_MINUTE:60}")
                .containsEntry("auth.rate-limit.register-per-minute", "${AUTH_REGISTER_PER_MINUTE:30}")
                .containsEntry("auth.cookie.max-age-seconds", "${AUTH_COOKIE_MAX_AGE_SECONDS:86400}");
    }

    private static void assertCleared(HttpResponse<String> response) {
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).isEqualTo("{\"success\":true,\"errorCode\":null}");
        assertThat(response.headers().firstValue("Set-Cookie").orElseThrow())
                .startsWith("session_token=;").contains("Max-Age=0", "HttpOnly", "SameSite=Lax", "Path=/");
    }

    private static Map<String, Object> headersWithoutDate(HttpResponse<String> response) {
        Map<String, Object> headers = new TreeMap<>(response.headers().map());
        headers.remove("date");
        return headers;
    }
}
