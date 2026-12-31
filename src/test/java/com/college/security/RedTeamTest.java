package com.college.security;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.ByteArrayInputStream;
import java.net.Socket;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;

class RedTeamTest extends SecurityTestBase {

    // --- Enumeration ---

    @Test
    void unknownEmailAndWrongPasswordAreIndistinguishable() throws Exception {
        String email = newEmail();
        register(email, PASSWORD);
        HttpResponse<String> wrongPassword = login(email, "Wrong!2026");
        HttpResponse<String> unknownEmail = login(newEmail(), "Wrong!2026");
        assertRejected(wrongPassword, 401, 5);
        assertRejected(unknownEmail, 401, 5);
        assertThat(headersWithoutDate(unknownEmail)).isEqualTo(headersWithoutDate(wrongPassword));
    }

    @Test
    void responseTimeDoesNotRevealWhetherTheEmailExists() throws Exception {
        List<Long> known = new ArrayList<>();
        List<Long> unknown = new ArrayList<>();
        for (int i = 0; i < 12; i++) {
            String email = newEmail(); // A new one each time, so the cooldown does not interfere
            register(email, PASSWORD);
            known.add(loginNanos(email));
            unknown.add(loginNanos(newEmail()));
        }
        // Skipping BCrypt for unknown emails would make them many times faster.
        assertThat((double) median(unknown) / median(known)).isBetween(0.5, 2.0);
    }

    // --- Mass assignment ---

    @Test
    void privilegedFieldsInTheBodyAreIgnored() throws Exception {
        String email = newEmail();
        Map<String, Object> body = registration(email, PASSWORD);
        body.putAll(Map.of("id", 1, "userId", 1, "role", "ADMIN", "isAdmin", true, "verified", true,
                "dataset", "SIMULATION", "weight", 1000, "passwordHash", "x", "captchaPassed", true));
        body.put("password_hash", "x");
        JsonNode user = userIn(postJson("/auth/register", body));
        assertThat(user.properties()).extracting(Map.Entry::getKey)
                .containsExactlyInAnyOrder("id", "email", "fullName", "department");
        Map<String, Object> row = jdbc.queryForMap("SELECT * FROM users WHERE email = ?", email);
        assertThat(row).containsEntry("dataset", "REAL").containsEntry("id", user.get("id").asLong());
        assertThat((String) row.get("password_hash")).startsWith("$2a$");

        String other = newEmail();
        register(other, PASSWORD);
        Map<String, Object> login = registration(other, PASSWORD);
        login.put("userId", user.get("id").asLong());
        login.put("role", "ADMIN");
        assertThat(userIn(postJson("/auth/login", login)).get("email").asText()).isEqualTo(other);
    }

    // --- XSS and deceptive text ---

    @ParameterizedTest
    @ValueSource(strings = {"<script>alert(1)</script>", "<img src=x onerror=alert(1)>", "\"><svg onload=alert(1)>",
            "javascript:alert(document.cookie)", "{{constructor.constructor('alert(1)')()}}"})
    void markupIsReturnedOnlyAsJsonText(String payload) throws Exception {
        Map<String, Object> body = registration(newEmail(), PASSWORD);
        body.put("fullName", payload);
        body.put("department", payload);
        HttpResponse<String> response = me(cookieOf(postJson("/auth/register", body)));
        assertThat(userIn(response).get("fullName").asText()).isEqualTo(payload);
        assertThat(response.headers().firstValue("Content-Type").orElseThrow()).startsWith("application/json");
        assertThat(response.headers().firstValue("X-Content-Type-Options")).hasValue("nosniff");
    }

    @Test
    void invisibleAndDirectionChangingCharactersAreRemovedFromNames() throws Exception {
        Map<String, Object> body = registration(newEmail(), PASSWORD);
        body.put("fullName", "Dana\u202E\u200B Levi\u2066");
        assertThat(userIn(postJson("/auth/register", body)).get("fullName").asText()).isEqualTo("Dana Levi");

        String email = newEmail();
        body = registration(email, PASSWORD);
        body.put("fullName", "\u200B\u200F");
        assertRejected(postJson("/auth/register", body), 400, 3);
        assertThat(userCount(email)).isZero();
    }

    @Test
    void brokenUnicodeAndNullCharactersAreAValidationError() throws Exception {
        for (String name : new String[]{"Da\\ud800na", "Da\\u0000na", "Da\\u001bna"}) {
            String email = newEmail();
            assertRejected(postRaw("/auth/register", "application/json", "{\"email\":\"" + email
                    + "\",\"password\":\"" + PASSWORD + "\",\"fullName\":\"" + name + "\"}"), 400, 3);
            assertThat(userCount(email)).isZero();
        }
    }

    // --- Cross-origin ---

    @ParameterizedTest
    @ValueSource(strings = {"https://evil.example", "http://localhost:5173.evil.example", "http://localhost:5174",
            "https://localhost:5173", "null"})
    void otherOriginsCannotUseTheSession(String origin) throws Exception {
        String cookie = registeredCookie(newEmail());
        HttpResponse<String> read = send(request("/auth/me").header("Cookie", cookie).header("Origin", origin).GET());
        assertThat(read.statusCode()).isEqualTo(403);
        assertThat(read.body()).doesNotContain(TEST_DOMAIN);
        assertThat(read.headers().firstValue("Access-Control-Allow-Origin")).isEmpty();

        HttpResponse<String> logout = send(request("/auth/logout").header("Cookie", cookie).header("Origin", origin)
                .POST(HttpRequest.BodyPublishers.noBody()));
        assertThat(logout.statusCode()).isEqualTo(403);
        assertThat(me(cookie).statusCode()).as("the forged logout did nothing").isEqualTo(200);
    }

    @Test
    void ourClientGetsItsExactOriginAndNeverAWildcard() throws Exception {
        String cookie = registeredCookie(newEmail());
        HttpResponse<String> response =
                send(request("/auth/me").header("Cookie", cookie).header("Origin", ORIGIN).GET());
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.headers().allValues("Access-Control-Allow-Origin")).containsExactly(ORIGIN);
        assertThat(response.headers().firstValue("Access-Control-Allow-Credentials")).hasValue("true");
    }

    @ParameterizedTest
    @ValueSource(strings = {"text/plain", "application/x-www-form-urlencoded", "multipart/form-data; boundary=x"})
    void contentTypesOfPlainHtmlFormsAreRejected(String contentType) throws Exception {
        String email = newEmail();
        assertRejected(postRaw("/auth/register", contentType, json.writeValueAsString(registration(email, PASSWORD))),
                415, 3);
        assertThat(userCount(email)).isZero();
    }

    // --- Headers and server details ---

    @ParameterizedTest
    @CsvSource({"GET, /auth/me", "GET, /no-such-path", "POST, /auth/logout", "DELETE, /auth/login", "GET, /error"})
    void everyResponseHasSecurityHeadersAndNoServerDetails(String method, String path) throws Exception {
        HttpResponse<String> response = send(request(path).method(method, HttpRequest.BodyPublishers.noBody()));
        Map<String, List<String>> headers = response.headers().map();
        assertThat(headers).containsEntry("X-Content-Type-Options", List.of("nosniff"))
                .containsEntry("X-Frame-Options", List.of("DENY"))
                .containsEntry("Cache-Control", List.of("no-store"))
                .containsEntry("Referrer-Policy", List.of("no-referrer"))
                .containsEntry("Content-Security-Policy", List.of("default-src 'none'; frame-ancestors 'none'"));
        assertThat(headers).doesNotContainKeys("Server", "X-Powered-By");
        assertThat(response.body()).doesNotContainIgnoringCase("tomcat").doesNotContainIgnoringCase("exception");
    }

    @Test
    void requestsTomcatRejectsByItselfDoNotRevealTheVersion() throws Exception {
        for (String firstLine : new String[]{"GET /%zz HTTP/1.1", "GET /<script> HTTP/1.1", "BAD\u0001 / HTTP/1.1",
                "TRACE /auth/me HTTP/1.1"}) {
            try (Socket socket = new Socket("localhost", port)) {
                socket.setSoTimeout(5000);
                socket.getOutputStream().write((firstLine + "\r\nHost: localhost\r\nCookie: session_token=secret\r\n"
                        + "Connection: close\r\n\r\n").getBytes(StandardCharsets.ISO_8859_1));
                String answer = new String(socket.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
                assertThat(answer).as(firstLine).startsWith("HTTP/1.1 4").doesNotContainIgnoringCase("tomcat")
                        .doesNotContain("session_token=secret", "Exception");
            }
        }
    }

    // --- Oversized bodies ---

    @Test
    void oversizedBodyIsRejectedWithoutReadingIt() throws Exception {
        String email = newEmail();
        Map<String, Object> body = registration(email, PASSWORD);
        body.put("padding", "x".repeat(100_000));
        assertRejected(postJson("/auth/register", body), 413, 3);
        assertThat(userCount(email)).isZero();
    }

    @Test
    void bodyWithoutADeclaredLengthIsRejected() throws Exception {
        String email = newEmail();
        byte[] body = json.writeValueAsBytes(registration(email, PASSWORD));
        HttpResponse<String> response = send(request("/auth/register").header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofInputStream(() -> new ByteArrayInputStream(body))));
        assertRejected(response, 411, 3);
        assertThat(userCount(email)).isZero();
    }

    // --- Simultaneous attacks ---

    @Test
    void parallelGuessesCannotExceedTheCooldownLimit() throws Exception {
        String email = newEmail();
        register(email, PASSWORD);
        List<Integer> statuses = inParallel(30, () -> login(email, "Wrong!2026"));
        assertThat(Collections.frequency(statuses, 401)).as("passwords checked").isLessThanOrEqualTo(5);
        assertThat(statuses).containsOnly(401, 429);
        assertRejected(login(email, PASSWORD), 429, 7);
    }

    @Test
    void parallelRegistrationsCreateOneAccount() throws Exception {
        String email = newEmail();
        List<Integer> statuses = inParallel(10, () -> register(email, PASSWORD));
        assertThat(Collections.frequency(statuses, 200)).isEqualTo(1);
        assertThat(Collections.frequency(statuses, 409)).isEqualTo(9);
        assertThat(userCount(email)).isEqualTo(1);
    }

    private interface Call {
        HttpResponse<String> run() throws Exception;
    }

    private static List<Integer> inParallel(int count, Call call) {
        var pool = java.util.concurrent.Executors.newFixedThreadPool(count);
        try {
            List<CompletableFuture<Integer>> futures = new ArrayList<>();
            for (int i = 0; i < count; i++) {
                futures.add(CompletableFuture.supplyAsync(() -> {
                    try {
                        return call.run().statusCode();
                    } catch (Exception e) {
                        throw new IllegalStateException(e);
                    }
                }, pool));
            }
            return futures.stream().map(CompletableFuture::join).toList();
        } finally {
            pool.shutdown();
        }
    }

    private long loginNanos(String email) throws Exception {
        long start = System.nanoTime();
        assertRejected(login(email, "Wrong!2026"), 401, 5);
        return System.nanoTime() - start;
    }

    private static long median(List<Long> values) {
        return values.stream().sorted().toList().get(values.size() / 2);
    }

    private static Map<String, List<String>> headersWithoutDate(HttpResponse<String> response) {
        Map<String, List<String>> headers = new java.util.TreeMap<>(response.headers().map());
        headers.remove("date");
        return headers;
    }
}
