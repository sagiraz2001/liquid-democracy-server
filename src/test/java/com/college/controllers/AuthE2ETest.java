package com.college.controllers;

import com.college.utils.ErrorCodes;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Real HTTP requests to a running server, down to PostgreSQL, with no mocks.
 * Needs a running PostgreSQL (DB_URL, DB_USERNAME, DB_PASSWORD).
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class AuthE2ETest {

    private static final String TEST_DOMAIN = "@auth-test.invalid";
    private static final String PASSWORD = "AirFlow!2026";
    private static final String SET_COOKIE = "Set-Cookie";

    @LocalServerPort
    private int port;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private ObjectMapper json;

    private final HttpClient http = HttpClient.newHttpClient();
    private final String email = UUID.randomUUID() + TEST_DOMAIN;

    @AfterEach
    void removeTestUsers() {
        jdbc.update("DELETE FROM users WHERE email LIKE ?", "%" + TEST_DOMAIN);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("com.college.services.PasswordPolicyTest#invalidPasswords")
    void weakPasswordCreatesNoUserAndNoSession(String description, String password, String expectedMessage)
            throws Exception {
        HttpResponse<String> response = register(password);

        assertThat(response.statusCode()).isEqualTo(400);
        JsonNode body = json.readTree(response.body());
        assertThat(body.get("success").asBoolean()).isFalse();
        assertThat(body.get("errorCode").asInt()).isEqualTo(ErrorCodes.ERROR_CODE_VALIDATION_FAILED);
        assertThat(body.get("message").asText()).isEqualTo(expectedMessage);
        assertThat(response.headers().firstValue(SET_COOKIE)).isEmpty();
        assertThat(userCount()).isZero();
    }

    @Test
    void fullLifecycleWithAStrongPassword() throws Exception {
        // 1. Register
        HttpResponse<String> registered = register(PASSWORD);
        String firstCookie = assertSession(registered);
        String hash = jdbc.queryForObject("SELECT password_hash FROM users WHERE email = ?", String.class, email);
        assertThat(hash).matches("\\$2[aby]\\$\\d{2}\\$.{53}").doesNotContain(PASSWORD);

        // 2. The cookie identifies the user
        assertCurrentUser(me(firstCookie), hash);

        // 3. Logout clears the cookie
        HttpResponse<String> loggedOut = send(request("/auth/logout").header("Cookie", firstCookie)
                .POST(HttpRequest.BodyPublishers.noBody()));
        assertThat(loggedOut.statusCode()).isEqualTo(200);
        assertThat(loggedOut.headers().firstValue(SET_COOKIE).orElseThrow())
                .startsWith("session_token=;").contains("Max-Age=0", "HttpOnly", "SameSite=Lax", "Path=/");

        // 4. The old cookie no longer works, even if a client kept it
        assertError(me(firstCookie), 401, ErrorCodes.ERROR_CODE_INVALID_TOKEN);

        // 5. Wrong password
        assertError(login(email, "AirFlow!2027"), 401, ErrorCodes.ERROR_CODE_INVALID_CREDENTIALS);

        // 6. Right password opens a new session
        String secondCookie = assertSession(login(email, PASSWORD));
        assertThat(secondCookie).isNotEqualTo(firstCookie);
        assertCurrentUser(me(secondCookie), hash);
    }

    @Test
    void nonAsciiLoginPasswordLooksIdenticalForKnownAndUnknownEmails() throws Exception {
        assertSession(register(PASSWORD));
        HttpResponse<String> known = login(email, "אבגדהוזח");
        HttpResponse<String> unknown = login(UUID.randomUUID() + TEST_DOMAIN, "אבגדהוזח");
        assertError(known, 400, ErrorCodes.ERROR_CODE_VALIDATION_FAILED);
        assertError(unknown, 400, ErrorCodes.ERROR_CODE_VALIDATION_FAILED);
        assertThat(known.body()).isEqualTo(unknown.body());
    }

    private String assertSession(HttpResponse<String> response) throws Exception {
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(json.readTree(response.body()).get("success").asBoolean()).isTrue();
        String setCookie = response.headers().firstValue(SET_COOKIE).orElseThrow();
        assertThat(setCookie).matches("session_token=[A-Za-z0-9_-]{43};.*").contains("HttpOnly", "SameSite=Lax");
        return setCookie.substring(0, setCookie.indexOf(';'));
    }

    private void assertCurrentUser(HttpResponse<String> response, String hash) throws Exception {
        assertThat(response.statusCode()).isEqualTo(200);
        JsonNode user = json.readTree(response.body()).get("user");
        assertThat(user.get("email").asText()).isEqualTo(email);
        assertThat(user.get("fullName").asText()).isEqualTo("דנה לוי");
        assertThat(response.body()).doesNotContain(hash, PASSWORD).doesNotContainIgnoringCase("password");
    }

    private void assertError(HttpResponse<String> response, int status, int errorCode) throws Exception {
        assertThat(response.statusCode()).isEqualTo(status);
        assertThat(json.readTree(response.body()).get("errorCode").asInt()).isEqualTo(errorCode);
        assertThat(response.headers().firstValue(SET_COOKIE)).isEmpty();
    }

    private HttpResponse<String> register(String password) throws Exception {
        Map<String, String> body = new LinkedHashMap<>(); // Map.of() does not accept the null password case
        body.put("email", email);
        body.put("password", password);
        body.put("fullName", "דנה לוי");
        return postJson("/auth/register", body);
    }

    private HttpResponse<String> login(String loginEmail, String password) throws Exception {
        return postJson("/auth/login", Map.of("email", loginEmail, "password", password));
    }

    private HttpResponse<String> me(String cookie) throws Exception {
        return send(request("/auth/me").header("Cookie", cookie).GET());
    }

    private HttpResponse<String> postJson(String path, Map<String, String> body) throws Exception {
        return send(request(path).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body))));
    }

    private HttpRequest.Builder request(String path) {
        return HttpRequest.newBuilder(URI.create("http://localhost:" + port + path));
    }

    private HttpResponse<String> send(HttpRequest.Builder request) throws Exception {
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private int userCount() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM users WHERE email = ?", Integer.class, email);
    }
}
