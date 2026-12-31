package com.college.services;

import com.college.config.WebConfig;
import com.college.controllers.AuthController;
import com.college.controllers.GlobalExceptionHandler;
import com.college.models.User;
import com.college.repositories.TokenRepository;
import com.college.repositories.UserRepository;
import com.college.utils.ErrorCodes;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.http.HttpMessageConvertersAutoConfiguration;
import org.springframework.boot.autoconfigure.jackson.JacksonAutoConfiguration;
import org.springframework.boot.autoconfigure.web.client.RestClientAutoConfiguration;
import org.springframework.boot.autoconfigure.web.servlet.WebMvcAutoConfiguration;
import org.springframework.boot.convert.ApplicationConversionService;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.WebApplicationContext;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Registration over HTTP in every mode, with the real application.properties and no captchaToken. */
class CaptchaModeIntegrationTest {

    private final UserRepository users = mock(UserRepository.class);

    // Explicit empty key: the result must not depend on RECAPTCHA_* variables of the developer's machine.
    private final WebApplicationContextRunner runner = new WebApplicationContextRunner()
            .withInitializer(new ConfigDataApplicationContextInitializer())
            // SpringApplication installs this converter; the runner does not.
            .withInitializer(context -> context.getBeanFactory()
                    .setConversionService(ApplicationConversionService.getSharedInstance()))
            .withConfiguration(AutoConfigurations.of(JacksonAutoConfiguration.class,
                    HttpMessageConvertersAutoConfiguration.class, RestClientAutoConfiguration.class,
                    WebMvcAutoConfiguration.class))
            .withUserConfiguration(WebConfig.class, AuthController.class, GlobalExceptionHandler.class,
                    AuthService.class, LoginAttemptService.class, IpRateLimiter.class, GoogleRecaptchaVerifier.class)
            .withBean(UserRepository.class, () -> users)
            .withBean(TokenRepository.class, () -> mock(TokenRepository.class))
            .withBean(TransactionTemplate.class,
                    () -> new TransactionTemplate(mock(PlatformTransactionManager.class)));

    @Test
    void autoWithoutKeyLetsRegistrationWork() {
        assertRegistration(200, null, "RECAPTCHA_MODE=auto", "RECAPTCHA_SECRET_KEY=");
    }

    @Test
    void autoWithKeyRejectsAMissingToken() {
        assertRegistration(403, ErrorCodes.ERROR_CODE_CAPTCHA_FAILED,
                "RECAPTCHA_MODE=auto", "RECAPTCHA_SECRET_KEY=test-secret");
    }

    @Test
    void strictWithoutKeyRejects() {
        assertRegistration(403, ErrorCodes.ERROR_CODE_CAPTCHA_FAILED,
                "RECAPTCHA_MODE=strict", "RECAPTCHA_SECRET_KEY=");
    }

    @Test
    void disabledLetsRegistrationWork() {
        assertRegistration(200, null, "RECAPTCHA_MODE=disabled", "RECAPTCHA_SECRET_KEY=test-secret");
    }

    @Test
    void unknownModeStopsTheStartup() {
        runner.withPropertyValues("RECAPTCHA_MODE=off-please").run(context ->
                assertThat(context).getFailure().hasStackTraceContaining("off-please"));
    }

    private void assertRegistration(int httpStatus, Integer errorCode, String... properties) {
        when(users.create(any(), any(), any(), any(), any()))
                .thenReturn(new User(1, "dana@airflow.co.il", "Dana", null, "COMMUNITY"));
        runner.withPropertyValues(properties).run(context -> {
            assertThat(context).hasNotFailed();
            MockMvc mvc = MockMvcBuilders.webAppContextSetup((WebApplicationContext) context.getSourceApplicationContext())
                    .build();
            mvc.perform(post("/auth/register").contentType(MediaType.APPLICATION_JSON).content("""
                            {"email":"dana@airflow.co.il","password":"AirFlow!2026","fullName":"Dana"}"""))
                    .andExpect(status().is(httpStatus))
                    .andExpect(jsonPath("$.errorCode").value(errorCode));
        });
    }
}
