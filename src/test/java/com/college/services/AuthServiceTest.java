package com.college.services;

import com.college.exceptions.ApiException;
import com.college.repositories.TokenRepository;
import com.college.repositories.UserRepository;
import com.college.requests.LoginRequest;
import com.college.requests.RegisterRequest;
import com.college.utils.ErrorCodes;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** Order of the security checks: a rejected request must never reach the next layer. */
class AuthServiceTest {

    private static final String EMAIL = "dana@airflow.co.il";
    private static final String PASSWORD = "AirFlow!2026";
    private static final String IP = "10.0.0.1";

    private final UserRepository users = mock(UserRepository.class);
    private final TokenRepository tokens = mock(TokenRepository.class);
    private final CaptchaVerifier captcha = mock(CaptchaVerifier.class);
    private final LoginAttemptService attempts = new LoginAttemptService(Clock.systemUTC());
    private final AuthService service = authService(3600);

    @Test
    void failedCaptchaOnRegisterNeverReachesTheDatabase() {
        assertError(() -> service.register(new RegisterRequest(EMAIL, PASSWORD, "Dana", null, "bad"), IP),
                ErrorCodes.ERROR_CODE_CAPTCHA_FAILED);
        verify(captcha).verify("bad", "register");
        verifyNoInteractions(users, tokens);
    }

    @Test
    void failedCaptchaOnLoginNeverReachesTheDatabase() {
        assertError(() -> service.login(new LoginRequest(EMAIL, PASSWORD, "bad"), IP),
                ErrorCodes.ERROR_CODE_CAPTCHA_FAILED);
        verify(captcha).verify("bad", "login");
        verifyNoInteractions(users, tokens);
    }

    @Test
    void cooldownRejectsBeforeCaptchaAndDatabase() {
        for (int i = 0; i < 5; i++) {
            attempts.tryStartAttempt(EMAIL, IP);
        }
        assertError(() -> service.login(new LoginRequest("  DANA@airflow.co.il ", PASSWORD, "ok"), IP),
                ErrorCodes.ERROR_CODE_TOO_MANY_ATTEMPTS);
        verifyNoInteractions(captcha, users, tokens);
    }

    @ParameterizedTest
    @CsvSource(nullValues = "NULL", value = {
            "NULL, AirFlow!2026, Dana, NULL",
            "not-an-email, AirFlow!2026, Dana, NULL",
            "a@b, AirFlow!2026, Dana, NULL",
            "dana@airflow.co.il, NULL, Dana, NULL",
            "dana@airflow.co.il, airflow2026, Dana, NULL",
            "dana@airflow.co.il, AirFlow!2026, NULL, NULL",
            "dana@airflow.co.il, AirFlow!2026, '  ', NULL",
    })
    void invalidRegistrationIsRejectedBeforeCaptcha(String email, String password, String name, String department) {
        assertInvalid(new RegisterRequest(email, password, name, department, "ok"));
    }

    @Test
    void valuesOverTheMaximumLengthAreRejected() {
        assertInvalid(new RegisterRequest("a".repeat(250) + "@airflow.co.il", PASSWORD, "Dana", null, "ok"));
        assertInvalid(new RegisterRequest(EMAIL, "A!" + "p".repeat(127), "Dana", null, "ok"));
        assertInvalid(new RegisterRequest(EMAIL, PASSWORD, "n".repeat(121), null, "ok"));
        assertInvalid(new RegisterRequest(EMAIL, PASSWORD, "Dana", "d".repeat(101), "ok"));
    }

    @Test
    void controlCharactersInTextAreRejected() {
        assertInvalid(new RegisterRequest(EMAIL, PASSWORD, "Da\u0000na", null, "ok"));
        assertInvalid(new RegisterRequest(EMAIL, PASSWORD, "Dana", "HQ\u0000", "ok"));
    }

    @Test
    void invalidLoginInputIsRejectedBeforeCaptcha() {
        assertError(() -> service.login(new LoginRequest("nope", PASSWORD, "ok"), IP),
                ErrorCodes.ERROR_CODE_VALIDATION_FAILED);
        for (String password : new String[]{null, "   ", "a".repeat(129), "אבגדהוזח"}) {
            assertError(() -> service.login(new LoginRequest(EMAIL, password, "ok"), IP),
                    ErrorCodes.ERROR_CODE_VALIDATION_FAILED);
        }
        verifyNoInteractions(captcha, users, tokens);
    }

    @Test
    void shortLoginPasswordIsAnOrdinaryFailureThatCountsTowardsTheCooldown() {
        when(captcha.verify(any(), any())).thenReturn(true);
        for (int i = 0; i < 5; i++) {
            assertError(() -> service.login(new LoginRequest(EMAIL, "short", "ok"), IP),
                    ErrorCodes.ERROR_CODE_INVALID_CREDENTIALS);
        }
        assertError(() -> service.login(new LoginRequest(EMAIL, "short", "ok"), IP),
                ErrorCodes.ERROR_CODE_TOO_MANY_ATTEMPTS);
    }

    @Test
    void missingSessionTokenIsRejectedWithoutTheDatabase() {
        assertError(() -> service.resolveAuthenticatedUser(null), ErrorCodes.ERROR_CODE_INVALID_TOKEN);
        assertError(() -> service.resolveAuthenticatedUser(" "), ErrorCodes.ERROR_CODE_INVALID_TOKEN);
        verifyNoInteractions(tokens);
    }

    @Test
    void requestObjectsDoNotPrintSecrets() {
        assertThat(new LoginRequest(EMAIL, PASSWORD, "captcha-value").toString())
                .doesNotContain(PASSWORD, "captcha-value");
        assertThat(new RegisterRequest(EMAIL, PASSWORD, "Dana", null, "captcha-value").toString())
                .doesNotContain(PASSWORD, "captcha-value");
    }

    @ParameterizedTest
    @ValueSource(longs = {-1, 0, 7 * 24 * 60 * 60 + 1, Long.MAX_VALUE})
    void sessionsCannotBeEndless(long sessionSeconds) {
        assertThatThrownBy(() -> authService(sessionSeconds)).isInstanceOf(IllegalArgumentException.class);
    }

    private AuthService authService(long sessionSeconds) {
        return new AuthService(users, tokens, captcha, attempts, new IpRateLimiter(Clock.systemUTC(), 1000, 1000, 1000, 1000, 1000, 1000, 1000, 1000),
                new TransactionTemplate(mock(PlatformTransactionManager.class)), Clock.systemUTC(), sessionSeconds);
    }

    private void assertInvalid(RegisterRequest request) {
        when(captcha.verify(any(), any())).thenReturn(true);
        clearInvocations(captcha);
        assertError(() -> service.register(request, IP), ErrorCodes.ERROR_CODE_VALIDATION_FAILED);
        verifyNoInteractions(users, tokens);
        verify(captcha, never()).verify(any(), any());
    }

    private static void assertError(ThrowingCallable call, int errorCode) {
        ApiException error = catchThrowableOfType(ApiException.class, call);
        assertThat(error).isNotNull();
        assertThat(error.getErrorCode()).isEqualTo(errorCode);
    }
}
