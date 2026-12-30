package com.college.controllers;

import com.college.services.CaptchaVerifier;
import com.college.utils.DbUtils;
import com.college.utils.ErrorCodes;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Full HTTP-to-PostgreSQL flow. Needs a running PostgreSQL (DB_URL, DB_USERNAME, DB_PASSWORD). */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class AuthFlowIntegrationTest {

    // Reserved domain: cleanup can only ever match users created by this class.
    private static final String TEST_DOMAIN = "@auth-test.invalid";
    private static final String PASSWORD = "AirFlow!2026";
    private static final String COOKIE = "session_token";
    private static final String ORIGIN = "http://localhost:5173";

    @Autowired
    private MockMvc mvc;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private DbUtils dbUtils;
    @Autowired
    private ObjectMapper json;
    @MockitoBean
    private CaptchaVerifier captcha;

    private final String email = UUID.randomUUID() + TEST_DOMAIN;

    @BeforeEach
    void captchaPasses() {
        when(captcha.verify(any(), any())).thenReturn(true);
    }

    @AfterEach
    void removeTestUsers() {
        jdbc.update("DELETE FROM users WHERE email LIKE ?", "%" + TEST_DOMAIN);
    }

    @Test
    void registerSetsSecureCookieAndMeSucceeds() throws Exception {
        MvcResult result = register(" " + email.toUpperCase() + " ", PASSWORD)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.user.email").value(email))
                .andExpect(jsonPath("$.user.fullName").value("דנה לוי"))
                .andExpect(content().string(not(containsString("assword"))))
                .andReturn();

        String setCookie = result.getResponse().getHeader(HttpHeaders.SET_COOKIE);
        assertThat(setCookie).contains("HttpOnly", "SameSite=Lax", "Path=/", "Max-Age=86400")
                .doesNotContain("Secure");
        String rawToken = result.getResponse().getCookie(COOKIE).getValue();
        assertThat(rawToken).matches("[A-Za-z0-9_-]{43}");
        assertThat(result.getResponse().getContentAsString()).doesNotContain(rawToken);

        me(rawToken).andExpect(status().isOk())
                .andExpect(jsonPath("$.user.email").value(email))
                .andExpect(content().string(not(containsString("assword"))));
    }

    @Test
    void databaseStoresOnlyHashesAndTheRealDataset() throws Exception {
        String rawToken = registeredToken();

        Map<String, Object> row = jdbc.queryForMap("""
                SELECT u.password_hash, u.dataset, t.token_hash
                FROM users u JOIN tokens t ON t.user_id = u.id WHERE u.email = ?""", email);
        assertThat((String) row.get("password_hash")).startsWith("$2").doesNotContain(PASSWORD);
        assertThat(row.get("dataset")).isEqualTo("REAL");
        assertThat((String) row.get("token_hash")).matches("[0-9a-f]{64}").isNotEqualTo(rawToken);
    }

    @Test
    void duplicateEmailIsRejected() throws Exception {
        registeredToken();
        register(email.toUpperCase(), PASSWORD).andExpect(status().isConflict())
                .andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE))
                .andExpect(content().json(error(ErrorCodes.ERROR_CODE_EMAIL_TAKEN), true));
    }

    @Test
    void longestAllowedPasswordWorksAndIsNotTruncated() throws Exception {
        // BCrypt alone reads only 72 bytes, so it would miss a different last character.
        String longPassword = "A!" + "a".repeat(126);
        register(email, longPassword).andExpect(status().isOk());
        login(email, longPassword).andExpect(status().isOk());
        login(email, "A!" + "a".repeat(125) + "b").andExpect(status().isUnauthorized());
    }

    @Test
    void loginIssuesANewSession() throws Exception {
        String first = registeredToken();
        String second = login(email, PASSWORD).andExpect(status().isOk())
                .andExpect(jsonPath("$.user.email").value(email))
                .andReturn().getResponse().getCookie(COOKIE).getValue();
        assertThat(second).isNotEqualTo(first);
        me(second).andExpect(status().isOk());
    }

    @Test
    void wrongPasswordAndUnknownEmailLookIdentical() throws Exception {
        registeredToken();
        String expected = error(ErrorCodes.ERROR_CODE_INVALID_CREDENTIALS);
        login(email, "wrong-password").andExpect(status().isUnauthorized())
                .andExpect(content().json(expected, true));
        login(UUID.randomUUID() + TEST_DOMAIN, "wrong-password").andExpect(status().isUnauthorized())
                .andExpect(content().json(expected, true));
    }

    @Test
    void fiveFailuresTriggerCooldownEvenForTheRightPassword() throws Exception {
        registeredToken();
        for (int i = 0; i < 5; i++) {
            login(email, "wrong-password").andExpect(status().isUnauthorized());
        }
        login(email, PASSWORD).andExpect(status().isTooManyRequests())
                .andExpect(content().json(error(ErrorCodes.ERROR_CODE_TOO_MANY_ATTEMPTS), true));
    }

    @Test
    void failedCaptchaCreatesNoUserAndNoSession() throws Exception {
        when(captcha.verify(any(), any())).thenReturn(false);
        String expected = error(ErrorCodes.ERROR_CODE_CAPTCHA_FAILED);
        register(email, PASSWORD).andExpect(status().isForbidden()).andExpect(content().json(expected, true));
        login(email, PASSWORD).andExpect(status().isForbidden()).andExpect(content().json(expected, true));
        assertThat(userCount()).isZero();
    }

    @Test
    void logoutRevokesTheTokenAndClearsTheCookie() throws Exception {
        String rawToken = registeredToken();
        MvcResult result = mvc.perform(post("/auth/logout").cookie(new Cookie(COOKIE, rawToken)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.success").value(true)).andReturn();
        assertThat(result.getResponse().getHeader(HttpHeaders.SET_COOKIE))
                .startsWith(COOKIE + "=;").contains("Max-Age=0", "Path=/", "HttpOnly", "SameSite=Lax");

        assertThat(jdbc.queryForObject("SELECT t.revoked FROM tokens t JOIN users u ON u.id = t.user_id "
                + "WHERE u.email = ?", Boolean.class, email)).isTrue();
        assertInvalidToken(me(rawToken));
    }

    @Test
    void logoutWithoutACookieStillSucceeds() throws Exception {
        mvc.perform(post("/auth/logout")).andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.SET_COOKIE, containsString("Max-Age=0")));
    }

    @Test
    void missingForgedAndExpiredCookiesAreUnauthorized() throws Exception {
        assertInvalidToken(mvc.perform(get("/auth/me")));
        assertInvalidToken(me("forged-token"));

        String rawToken = registeredToken();
        jdbc.update("UPDATE tokens SET expires_at = NOW() WHERE user_id = (SELECT id FROM users WHERE email = ?)",
                email);
        assertInvalidToken(me(rawToken));
    }

    @Test
    void usersTableAcceptsOnlyKnownDatasets() {
        for (String dataset : new String[]{"REAL", "SIMULATION", "TEST_4"}) {
            insertUser(dataset);
        }
        assertThatThrownBy(() -> insertUser("OTHER")).isInstanceOf(DataIntegrityViolationException.class);
        assertThat(jdbc.queryForObject("""
                SELECT COUNT(*) FROM pg_indexes
                WHERE schemaname = current_schema() AND indexname = 'idx_users_dataset'""", Integer.class)).isEqualTo(1);
    }

    @Test
    void repeatedStartupKeepsExistingData() throws Exception {
        String rawToken = registeredToken();
        dbUtils.run(null);
        assertThat(userCount()).isEqualTo(1);
        me(rawToken).andExpect(status().isOk());
    }

    @Test
    void corsAllowsCredentialsOnlyForTheConfiguredOrigin() throws Exception {
        for (String path : new String[]{"/auth/login", "/get-system-info"}) {
            String method = path.startsWith("/auth") ? "POST" : "GET";
            mvc.perform(options(path).header(HttpHeaders.ORIGIN, ORIGIN)
                            .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, method)
                            .header(HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS, "content-type"))
                    .andExpect(status().isOk())
                    .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, ORIGIN))
                    .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_CREDENTIALS, "true"));
        }
        mvc.perform(post("/auth/logout").header(HttpHeaders.ORIGIN, "http://evil.example"))
                .andExpect(status().isForbidden())
                .andExpect(header().doesNotExist(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN));
    }

    @Test
    void unknownPathReturnsACleanNotFound() throws Exception {
        mvc.perform(get("/no-such-path")).andExpect(status().isNotFound())
                .andExpect(content().json(error(ErrorCodes.ERROR_CODE_NOT_FOUND), true));
    }

    private void insertUser(String dataset) {
        jdbc.update("INSERT INTO users (email, password_hash, full_name, dataset) VALUES (?, ?, ?, ?)",
                UUID.randomUUID() + TEST_DOMAIN, "x", "Test", dataset);
    }

    private ResultActions register(String email, String password) throws Exception {
        Map<String, String> body = new LinkedHashMap<>();
        body.put("email", email);
        body.put("password", password);
        body.put("fullName", "דנה לוי");
        body.put("captchaToken", "test-token");
        return postJson("/auth/register", body);
    }

    private ResultActions login(String email, String password) throws Exception {
        return postJson("/auth/login", Map.of("email", email, "password", password, "captchaToken", "test-token"));
    }

    private ResultActions postJson(String path, Map<String, String> body) throws Exception {
        return mvc.perform(post(path).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body)));
    }

    private ResultActions me(String rawToken) throws Exception {
        return mvc.perform(get("/auth/me").cookie(new Cookie(COOKIE, rawToken)));
    }

    private String registeredToken() throws Exception {
        return register(email, PASSWORD).andExpect(status().isOk())
                .andReturn().getResponse().getCookie(COOKIE).getValue();
    }

    private void assertInvalidToken(ResultActions result) throws Exception {
        result.andExpect(status().isUnauthorized())
                .andExpect(content().json(error(ErrorCodes.ERROR_CODE_INVALID_TOKEN), true));
    }

    private int userCount() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM users WHERE email = ?", Integer.class, email);
    }

    private static String error(int errorCode) {
        return "{\"success\":false,\"errorCode\":" + errorCode + "}";
    }
}
