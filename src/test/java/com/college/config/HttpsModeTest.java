package com.college.config;

import com.college.controllers.AuthController;
import com.college.models.AuthSession;
import com.college.models.User;
import com.college.services.AuthService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;

/** AUTH_COOKIE_SECURE=true, for a deployment behind HTTPS. */
class HttpsModeTest {

    @Test
    void cookieIsSecureAndBrowsersAreToldToStayOnHttps() throws Exception {
        AuthService authService = mock(AuthService.class);
        when(authService.login(any(), any()))
                .thenReturn(new AuthSession(new User(1, "dana@airflow.co.il", "Dana", null, "COMMUNITY"), "token", 60));
        MockMvcBuilders.standaloneSetup(new AuthController(authService, true))
                .addFilters(new SecurityFilter(new ObjectMapper(), true)).build()
                .perform(post("/auth/login").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(header().string("Set-Cookie", containsString("; Secure")))
                .andExpect(header().string("Strict-Transport-Security", "max-age=31536000"));
    }
}
