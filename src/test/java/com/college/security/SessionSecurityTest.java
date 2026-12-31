package com.college.security;

import com.fasterxml.jackson.databind.JsonNode;
import com.college.services.AuthService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class SessionSecurityTest extends SecurityTestBase {

    @Autowired
    private AuthService authService;

    @Test
    void passwordIsStoredOnlyAsASaltedOneWayHash() throws Exception {
        String first = newEmail();
        String second = newEmail();
        Map<String, Object> body = registration(first, PASSWORD);
        body.put("department", "תחזוקה");
        assertThat(postJson("/auth/register", body).statusCode()).isEqualTo(200);
        register(second, PASSWORD);

        Map<String, Object> row = jdbc.queryForMap("SELECT * FROM users WHERE email = ?", first);
        assertThat(row).containsEntry("full_name", "דנה לוי").containsEntry("department", "תחזוקה")
                .containsEntry("dataset", "REAL");
        assertThat(row.get("created_at")).isNotNull();

        String hash = (String) row.get("password_hash");
        assertThat(hash).matches("\\$2a\\$1\\d\\$[./A-Za-z0-9]{53}"); // BCrypt, cost 10 or more
        for (String algorithm : new String[]{"MD5", "SHA-1", "SHA-256"}) {
            byte[] digest = MessageDigest.getInstance(algorithm).digest(PASSWORD.getBytes(StandardCharsets.UTF_8));
            assertThat(row.toString()).doesNotContain(PASSWORD, HexFormat.of().formatHex(digest),
                    Base64.getEncoder().encodeToString(digest));
        }
        String secondHash = jdbc.queryForObject("SELECT password_hash FROM users WHERE email = ?", String.class, second);
        assertThat(secondHash).isNotEqualTo(hash);

        assertThat(login(first, PASSWORD).statusCode()).isEqualTo(200);
    }

    @Test
    void tokensAreUniqueAndLookRandom() throws Exception {
        String email = newEmail();
        Set<String> tokens = new HashSet<>();
        int setBits = 0;
        int count = 30;
        tokens.add(tokenOf(registeredCookie(email)));
        while (tokens.size() < count) {
            assertThat(tokens.add(tokenOf(cookieOf(login(email, PASSWORD))))).as("unique token").isTrue();
        }
        for (String token : tokens) {
            byte[] bytes = Base64.getUrlDecoder().decode(token);
            assertThat(bytes).hasSize(32);
            for (byte value : bytes) {
                setBits += Integer.bitCount(value & 0xFF);
            }
        }
        // 7,680 random bits: half are 1, and 5% away is more than 8 standard deviations.
        assertThat(setBits / (count * 256.0)).isBetween(0.45, 0.55);
    }

    @Test
    void databaseHoldsNoUsableToken() throws Exception {
        String email = newEmail();
        String token = tokenOf(registeredCookie(email));
        Map<String, Object> row = jdbc.queryForMap(
                "SELECT t.* FROM tokens t JOIN users u ON u.id = t.user_id WHERE u.email = ?", email);
        assertThat(row.toString()).doesNotContain(token);
        assertRejected(me("session_token=" + row.get("token_hash")), 401, 8);
    }

    @Test
    void eachCookieResolvesOnlyToItsOwnUser() throws Exception {
        String emailA = newEmail();
        String emailB = newEmail();
        String cookieA = registeredCookie(emailA);
        String cookieB = registeredCookie(emailB);
        JsonNode userB = userIn(me(cookieB));
        assertThat(userB.get("email").asText()).isEqualTo(emailB);
        assertThat(userIn(me(cookieA)).get("email").asText()).isEqualTo(emailA);

        String idB = userB.get("id").asText();
        HttpResponse<String> byQuery = send(request("/auth/me?userId=" + idB + "&id=" + idB + "&email=" + emailB)
                .header("Cookie", cookieA).GET());
        assertThat(userIn(byQuery).get("email").asText()).isEqualTo(emailA);

        HttpResponse<String> byHeaders = send(request("/auth/me").header("Cookie", cookieA + "; userId=" + idB)
                .header("X-User-Id", idB).header("X-Forwarded-User", emailB).header("Authorization", "Bearer " + idB)
                .GET());
        assertThat(userIn(byHeaders).get("email").asText()).isEqualTo(emailA);

        HttpResponse<String> byBody = send(request("/auth/me").header("Cookie", cookieA)
                .header("Content-Type", "application/json")
                .method("GET", HttpRequest.BodyPublishers.ofString("{\"userId\":" + idB + "}")));
        assertThat(userIn(byBody).get("email").asText()).isEqualTo(emailA);

        // The token is accepted only from the cookie.
        assertRejected(send(request("/auth/me?" + cookieA).header("Authorization", "Bearer " + tokenOf(cookieA)).GET()),
                401, 8);

        // A logs out: B is not affected.
        logout(cookieA);
        assertRejected(me(cookieA), 401, 8);
        assertThat(userIn(me(cookieB)).get("email").asText()).isEqualTo(emailB);
    }

    @Test
    void tamperingWithAnyPartOfTheTokenFails() throws Exception {
        String cookie = registeredCookie(newEmail());
        String token = tokenOf(cookie);
        for (int i : new int[]{0, 1, 21, 41, 42}) {
            char changed = token.charAt(i) == 'A' ? 'B' : 'A';
            assertRejected(me("session_token=" + token.substring(0, i) + changed + token.substring(i + 1)), 401, 8);
        }
        assertRejected(me("session_token=" + token.substring(1)), 401, 8);
        assertRejected(me("session_token=" + token + "A"), 401, 8);
        assertRejected(me("session_token=" + token.toLowerCase()), 401, 8);
        assertRejected(me("SESSION_TOKEN=" + token), 401, 8);
        assertRejected(me("session_token="), 401, 8);
        assertThat(me(cookie).statusCode()).isEqualTo(200);
    }

    @Test
    void anAttackerCannotChooseTheSessionToken() throws Exception {
        String email = newEmail();
        String planted = "session_token=" + "A".repeat(43);
        HttpResponse<String> response = send(request("/auth/register").header("Cookie", planted)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(registration(email, PASSWORD)))));
        assertThat(cookieOf(response)).isNotEqualTo(planted);
        assertRejected(me(planted), 401, 8);
    }

    @Test
    void loggingInAgainRevokesTheSessionItReplaces() throws Exception {
        String email = newEmail();
        String oldCookie = registeredCookie(email);
        String otherDevice = cookieOf(login(email, PASSWORD));

        HttpResponse<String> response = send(request("/auth/login").header("Cookie", oldCookie)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(registration(email, PASSWORD)))));
        assertThat(me(cookieOf(response)).statusCode()).isEqualTo(200);
        assertRejected(me(oldCookie), 401, 8);
        assertThat(me(otherDevice).statusCode()).as("sessions of other browsers stay open").isEqualTo(200);
    }

    @Test
    void failedLoginDoesNotEndTheCurrentSession() throws Exception {
        String email = newEmail();
        String cookie = registeredCookie(email);
        send(request("/auth/login").header("Cookie", cookie).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(registration(email, "Wrong!2026")))));
        assertThat(me(cookie).statusCode()).isEqualTo(200);
    }

    @Test
    void loggedOutCookieCannotBeReplayed() throws Exception {
        String cookie = registeredCookie(newEmail());
        assertThat(logout(cookie).statusCode()).isEqualTo(200);
        assertRejected(me(cookie), 401, 8);
        assertThat(logout(cookie).statusCode()).as("a second logout is harmless").isEqualTo(200);
        assertRejected(me(cookie), 401, 8);
    }

    @Test
    void tokenLivesExactlyAsLongAsItsCookie() throws Exception {
        String email = newEmail();
        String header = register(email, PASSWORD).headers().firstValue("Set-Cookie").orElseThrow();
        assertThat(header).contains("Max-Age=86400", "HttpOnly", "SameSite=Lax", "Path=/");
        String ttl = "SELECT EXTRACT(EPOCH FROM t.expires_at - t.created_at)::int FROM tokens t "
                + "JOIN users u ON u.id = t.user_id WHERE u.email = ?";
        assertThat(jdbc.queryForObject(ttl, Integer.class, email)).isEqualTo(86400);
    }

    @Test
    void cleanupDeletesOnlyExpiredTokens() throws Exception {
        String expired = newEmail();
        String active = newEmail();
        registeredCookie(expired);
        String activeCookie = registeredCookie(active);
        jdbc.update("UPDATE tokens SET expires_at = NOW() WHERE user_id = (SELECT id FROM users WHERE email = ?)",
                expired);
        authService.deleteExpiredTokens();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM tokens t JOIN users u ON u.id = t.user_id "
                + "WHERE u.email IN (?, ?)", Integer.class, expired, active)).isEqualTo(1);
        assertThat(me(activeCookie).statusCode()).isEqualTo(200);
    }

    static String tokenOf(String cookie) {
        return cookie.substring(cookie.indexOf('=') + 1);
    }
}
