package com.college.services;

import com.fasterxml.jackson.annotation.JsonProperty;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.util.List;

/**
 * reCAPTCHA v3. When active it fails closed: anything other than a clear confirmation is a rejection.
 * It is skipped only in DISABLED mode, or in AUTO mode without a secret key (see CaptchaMode).
 */
@Service
public class GoogleRecaptchaVerifier implements CaptchaVerifier {

    private static final Logger LOGGER = LoggerFactory.getLogger(GoogleRecaptchaVerifier.class);
    private static final String VERIFY_URL = "https://www.google.com/recaptcha/api/siteverify";

    private final RestClient restClient;
    private final boolean skipped;
    private final String secretKey;
    private final double minScore;

    public GoogleRecaptchaVerifier(RestClient.Builder restClientBuilder,
                                   @Value("${recaptcha.mode}") CaptchaMode mode,
                                   @Value("${recaptcha.secret-key}") String secretKey,
                                   @Value("${recaptcha.min-score}") double minScore) {
        this.restClient = restClientBuilder.build();
        this.skipped = mode == CaptchaMode.DISABLED || (mode == CaptchaMode.AUTO && secretKey.isBlank());
        this.secretKey = secretKey;
        this.minScore = minScore;
        if (mode == CaptchaMode.DISABLED) {
            LOGGER.warn("reCAPTCHA is DISABLED (recaptcha.mode=disabled). Use this only in tests.");
        } else if (skipped) {
            LOGGER.warn("reCAPTCHA is running in local/grading fallback mode because RECAPTCHA_SECRET_KEY is not set: "
                    + "bots are not checked, and only the login cooldown is active. "
                    + "Set the key, or RECAPTCHA_MODE=strict, for a public deployment.");
        }
    }

    @Override
    public boolean verify(String captchaToken, String expectedAction) {
        if (skipped) {
            return true;
        }
        if (secretKey.isBlank()) {
            LOGGER.warn("CAPTCHA rejected: RECAPTCHA_SECRET_KEY is not configured");
            return false;
        }
        if (captchaToken == null || captchaToken.isBlank()) {
            LOGGER.warn("CAPTCHA rejected: missing token");
            return false;
        }
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("secret", secretKey);
        form.add("response", captchaToken);
        try {
            SiteVerifyResponse answer = restClient.post().uri(VERIFY_URL)
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .body(form)
                    .retrieve()
                    .body(SiteVerifyResponse.class);
            return isAccepted(answer, expectedAction);
        } catch (RestClientException e) {
            LOGGER.warn("CAPTCHA rejected: provider request failed ({})", e.getClass().getSimpleName());
            return false;
        }
    }

    private boolean isAccepted(SiteVerifyResponse answer, String expectedAction) {
        if (answer == null || !answer.success()) {
            LOGGER.warn("CAPTCHA rejected by provider: {}", answer == null ? "empty answer" : answer.errorCodes());
            return false;
        }
        if (!expectedAction.equals(answer.action())) {
            LOGGER.warn("CAPTCHA rejected: action does not match {}", expectedAction);
            return false;
        }
        if (answer.score() == null || answer.score() < minScore) {
            LOGGER.warn("CAPTCHA rejected: score {} is below {}", answer.score(), minScore);
            return false;
        }
        return true;
    }

    private record SiteVerifyResponse(boolean success, Double score, String action,
                                      @JsonProperty("error-codes") List<String> errorCodes) {
    }
}
