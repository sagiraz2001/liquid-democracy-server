package com.college.services;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;

import java.io.IOException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

@ExtendWith(OutputCaptureExtension.class)
class GoogleRecaptchaVerifierTest {

    private static final String URL = "https://www.google.com/recaptcha/api/siteverify";

    private final RestClient.Builder builder = RestClient.builder();
    private final MockRestServiceServer google = MockRestServiceServer.bindTo(builder).build();

    private GoogleRecaptchaVerifier verifier(CaptchaMode mode, String secret) {
        return new GoogleRecaptchaVerifier(builder, mode, secret, 0.7);
    }

    @Test
    void acceptsValidAnswerAndSendsSecretAndTokenInTheBody() {
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("secret", "test-secret");
        form.add("response", "token");
        google.expect(requestTo(URL)).andExpect(method(HttpMethod.POST)).andExpect(content().formData(form))
                .andRespond(withSuccess("""
                        {"success":true,"score":0.7,"action":"login","hostname":"localhost"}""",
                        MediaType.APPLICATION_JSON));

        assertThat(verifier(CaptchaMode.AUTO, "test-secret").verify("token", "login")).isTrue();
        google.verify();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"success\":false,\"error-codes\":[\"timeout-or-duplicate\"]}",
            "{\"success\":true,\"score\":0.69,\"action\":\"login\"}",
            "{\"success\":true,\"score\":0.9,\"action\":\"register\"}",
            "{\"success\":true,\"score\":0.9}",
            "{\"success\":true,\"action\":\"login\"}",
            "{}",
            "not json"
    })
    void rejectsAnyAnswerThatIsNotFullyValid(String body) {
        google.expect(requestTo(URL)).andRespond(withSuccess(body, MediaType.APPLICATION_JSON));
        assertThat(verifier(CaptchaMode.AUTO, "test-secret").verify("token", "login")).isFalse();
    }

    @Test
    void rejectsWhenGoogleReturnsAnError() {
        google.expect(requestTo(URL)).andRespond(withServerError());
        assertThat(verifier(CaptchaMode.AUTO, "test-secret").verify("token", "login")).isFalse();
    }

    @Test
    void rejectsWhenGoogleIsUnreachable() {
        google.expect(requestTo(URL)).andRespond(withException(new IOException("down")));
        assertThat(verifier(CaptchaMode.AUTO, "test-secret").verify("token", "login")).isFalse();
    }

    @Test
    void strictModeWithKeyAlsoAsksGoogle() {
        google.expect(requestTo(URL)).andRespond(withSuccess(
                "{\"success\":true,\"score\":0.9,\"action\":\"login\"}", MediaType.APPLICATION_JSON));
        assertThat(verifier(CaptchaMode.STRICT, "test-secret").verify("token", "login")).isTrue();
        google.verify();
    }

    // No request is expected in the tests below, so any call to Google would fail them.

    @ParameterizedTest
    @EnumSource(value = CaptchaMode.class, names = {"AUTO", "STRICT"})
    void missingTokenIsRejectedWhenAKeyIsConfigured(CaptchaMode mode) {
        assertThat(verifier(mode, "test-secret").verify(null, "login")).isFalse();
        assertThat(verifier(mode, "test-secret").verify(" ", "login")).isFalse();
    }

    @Test
    void autoWithoutKeyFallsBackAndSkipsGoogle() {
        assertThat(verifier(CaptchaMode.AUTO, " ").verify(null, "login")).isTrue();
        assertThat(verifier(CaptchaMode.AUTO, "").verify("ignored", "register")).isTrue();
    }

    @Test
    void autoWithoutKeyWarnsAtStartup(CapturedOutput output) {
        verifier(CaptchaMode.AUTO, "");
        assertThat(output).contains("WARN", "fallback mode", "RECAPTCHA_SECRET_KEY");
    }

    @Test
    void strictWithoutKeyRejects() {
        assertThat(verifier(CaptchaMode.STRICT, " ").verify("token", "login")).isFalse();
    }

    @Test
    void disabledModeSkipsGoogleEvenWithAKey() {
        assertThat(verifier(CaptchaMode.DISABLED, "test-secret").verify(null, "login")).isTrue();
    }
}
