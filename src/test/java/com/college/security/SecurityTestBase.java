package com.college.security;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * An attacker's view: real HTTP to a running server, without the client's validation.
 * Needs a running PostgreSQL (DB_URL, DB_USERNAME, DB_PASSWORD).
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
abstract class SecurityTestBase {

    static final String TEST_DOMAIN = "@auth-test.invalid";
    static final String PASSWORD = "AirFlow!2026";
    static final String ORIGIN = "http://localhost:5173";

    @LocalServerPort
    int port;
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    ObjectMapper json;

    final HttpClient http = HttpClient.newHttpClient();

    @AfterEach
    void removeTestUsers() {
        jdbc.update("DELETE FROM proposals WHERE created_by IN (SELECT id FROM users WHERE email LIKE ?)",
                "%" + TEST_DOMAIN);
        jdbc.update("DELETE FROM users WHERE email LIKE ?", "%" + TEST_DOMAIN);
    }

    static String newEmail() {
        return UUID.randomUUID() + TEST_DOMAIN;
    }

    static Map<String, Object> registration(String email, String password) {
        Map<String, Object> body = new HashMap<>(); // Map.of() does not accept null values
        body.put("email", email);
        body.put("password", password);
        body.put("fullName", "דנה לוי");
        return body;
    }

    HttpResponse<String> register(String email, String password) throws Exception {
        return postJson("/auth/register", registration(email, password));
    }

    HttpResponse<String> login(String email, String password) throws Exception {
        Map<String, Object> body = new HashMap<>();
        body.put("email", email);
        body.put("password", password);
        return postJson("/auth/login", body);
    }

    HttpResponse<String> me(String cookie) throws Exception {
        return send(request("/auth/me").header("Cookie", cookie).GET());
    }

    HttpResponse<String> logout(String cookie) throws Exception {
        return send(request("/auth/logout").header("Cookie", cookie).POST(HttpRequest.BodyPublishers.noBody()));
    }

    HttpResponse<String> postJson(String path, Object body) throws Exception {
        return postRaw(path, "application/json", json.writeValueAsString(body));
    }

    HttpResponse<String> postRaw(String path, String contentType, String body) throws Exception {
        return send(request(path).header("Content-Type", contentType).POST(HttpRequest.BodyPublishers.ofString(body)));
    }

    HttpRequest.Builder request(String path) {
        return HttpRequest.newBuilder(URI.create("http://localhost:" + port + path));
    }

    HttpResponse<String> send(HttpRequest.Builder request) throws Exception {
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    /** Registers a user and returns the cookie in the form a browser sends it: name=value. */
    String registeredCookie(String email) throws Exception {
        return cookieOf(register(email, PASSWORD));
    }

    static String cookieOf(HttpResponse<String> response) {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        String header = response.headers().firstValue("Set-Cookie").orElseThrow();
        return header.substring(0, header.indexOf(';'));
    }

    JsonNode userIn(HttpResponse<String> response) throws Exception {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        return json.readTree(response.body()).get("user");
    }

    /** The whole body is exactly success and errorCode, so nothing else can leak. No session is opened. */
    static void assertRejected(HttpResponse<String> response, int status, int errorCode) {
        assertThat(response.body()).isEqualTo("{\"success\":false,\"errorCode\":" + errorCode + "}");
        assertThat(response.statusCode()).isEqualTo(status);
        assertThat(response.headers().firstValue("Set-Cookie")).isEmpty();
    }

    int userCount(String email) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM users WHERE email = ?", Integer.class, email);
    }
}
