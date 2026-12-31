package com.college.security;

import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

import static org.assertj.core.api.Assertions.assertThat;

/** Real time passes here: the server runs with a 2-second session. */
@TestPropertySource(properties = "auth.cookie.max-age-seconds=2")
class TokenExpiryTest extends SecurityTestBase {

    @Test
    void expiredTokenIsRejectedAndLoginOpensANewSession() throws Exception {
        String email = newEmail();
        String cookie = registeredCookie(email);
        assertThat(me(cookie).statusCode()).isEqualTo(200);
        Thread.sleep(2200);
        assertRejected(me(cookie), 401, 8);
        assertThat(me(cookieOf(login(email, PASSWORD))).statusCode()).isEqualTo(200);
        assertRejected(me(cookie), 401, 8);
    }
}
