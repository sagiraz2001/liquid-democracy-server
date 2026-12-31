package com.college.security;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.web.client.RestClientCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.http.client.MockClientHttpResponse;
import org.springframework.test.context.TestPropertySource;
import org.springframework.web.util.UriComponentsBuilder;

import java.net.SocketTimeoutException;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The production verifier in strict mode, with only the network replaced: a fake Google answers the
 * siteverify requests. Test tokens have the form action:score:id, and each works once, as in Google.
 */
@TestPropertySource(properties = {"recaptcha.mode=strict", "recaptcha.secret-key=" + RecaptchaSecurityTest.SECRET})
class RecaptchaSecurityTest extends SecurityTestBase {

    static final String SECRET = "test-only-secret";

    @TestConfiguration
    static class FakeGoogle {
        final Set<String> usedTokens = new HashSet<>();
        int calls;

        @Bean
        RestClientCustomizer fakeGoogleCustomizer() {
            return builder -> builder.requestInterceptor((request, body, execution) -> {
                String form = new String(body, StandardCharsets.UTF_8);
                if (form.contains("outage-timeout")) {
                    calls++;
                    throw new SocketTimeoutException("Read timed out");
                }
                if (form.contains("outage-500")) {
                    calls++;
                    return new MockClientHttpResponse(new byte[0], HttpStatus.INTERNAL_SERVER_ERROR);
                }
                assertThat(request.getURI()).hasToString("https://www.google.com/recaptcha/api/siteverify");
                MockClientHttpResponse response = new MockClientHttpResponse(
                        answer(form).getBytes(StandardCharsets.UTF_8), HttpStatus.OK);
                response.getHeaders().setContentType(MediaType.APPLICATION_JSON);
                return response;
            });
        }

        private synchronized String answer(String form) {
            calls++;
            Map<String, String> fields = UriComponentsBuilder.newInstance().query(
                    java.net.URLDecoder.decode(form, StandardCharsets.UTF_8)).build().getQueryParams().toSingleValueMap();
            String[] token = fields.get("response").split(":");
            if (!SECRET.equals(fields.get("secret")) || token.length != 3 || !usedTokens.add(fields.get("response"))) {
                return "{\"success\":false,\"error-codes\":[\"timeout-or-duplicate\"]}";
            }
            return "{\"success\":true,\"action\":\"" + token[0] + "\",\"score\":" + token[1] + "}";
        }
    }

    @Autowired
    private FakeGoogle google;
    private final String email = newEmail();

    @BeforeEach
    void registerUser() throws Exception {
        assertThat(send("/auth/register", email, PASSWORD, token("register", "0.9")).statusCode()).isEqualTo(200);
        google.calls = 0;
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "   "})
    void missingTokenIsRejectedWithoutAskingGoogle(String captchaToken) throws Exception {
        assertBlocked(captchaToken);
        assertThat(google.calls).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"forged", "true", "login:0.69:a", "login:0.1:e", "login:0.0:b", "register:0.9:c", "vote:0.9:d"})
    void forgedLowScoreAndWrongActionTokensAreRejected(String captchaToken) throws Exception {
        assertBlocked(captchaToken);
        assertThat(google.calls).isEqualTo(2);
    }

    /** BE-22: when Google cannot answer, nobody gets in. */
    @ParameterizedTest
    @ValueSource(strings = {"outage-500", "outage-timeout"})
    void googleOutageFailsClosed(String captchaToken) throws Exception {
        assertBlocked(captchaToken);
        assertThat(google.calls).isEqualTo(2);
    }

    @Test
    void clientFlagsDoNotReplaceTheToken() throws Exception {
        Map<String, Object> body = new HashMap<>(Map.of("email", email, "password", PASSWORD, "captchaPassed", true,
                "passed", true, "score", 1.0, "success", true, "recaptchaToken", token("login", "0.9")));
        assertRejected(postJson("/auth/login", body), 403, 6);
        assertThat(google.calls).isZero();
    }

    @Test
    void validTokenWorksOnlyOnce() throws Exception {
        String captchaToken = token("login", "0.7");
        assertThat(send("/auth/login", email, PASSWORD, captchaToken).statusCode()).isEqualTo(200);
        assertRejected(send("/auth/login", email, PASSWORD, captchaToken), 403, 6);
    }

    @Test
    void rejectedCaptchaOnRegisterCreatesNoUser() throws Exception {
        String newUser = newEmail();
        assertRejected(send("/auth/register", newUser, PASSWORD, token("login", "0.9")), 403, 6);
        assertThat(userCount(newUser)).isZero();
    }

    /** The right password and an unknown email get the same answer, so no credentials were checked. */
    private void assertBlocked(String captchaToken) throws Exception {
        assertRejected(send("/auth/login", email, PASSWORD, captchaToken), 403, 6);
        assertRejected(send("/auth/login", newEmail(), PASSWORD, captchaToken), 403, 6);
    }

    private HttpResponse<String> send(String path, String email, String password, String captchaToken) throws Exception {
        Map<String, Object> body = registration(email, password);
        body.put("captchaToken", captchaToken);
        return postJson(path, body);
    }

    private static String token(String action, String score) {
        return action + ":" + score + ":" + UUID.randomUUID();
    }
}
