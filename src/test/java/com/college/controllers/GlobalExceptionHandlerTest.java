package com.college.controllers;

import com.college.services.AuthService;
import com.college.utils.ErrorCodes;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.jdbc.BadSqlGrammarException;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.CannotCreateTransactionException;

import java.sql.SQLException;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Full-body comparisons: any leaked message or stack trace would add text and fail. */
class GlobalExceptionHandlerTest {

    private final AuthService authService = mock(AuthService.class);
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new AuthController(authService, false))
            .setControllerAdvice(new GlobalExceptionHandler()).build();

    @Test
    void malformedJsonIsAValidationError() throws Exception {
        mvc.perform(post("/auth/login").contentType(MediaType.APPLICATION_JSON).content("{bad"))
                .andExpect(status().isBadRequest())
                .andExpect(content().json(body(ErrorCodes.ERROR_CODE_VALIDATION_FAILED), true));
    }

    @Test
    void sqlErrorDoesNotLeakDetails() throws Exception {
        when(authService.resolveAuthenticatedUser(any())).thenThrow(
                new BadSqlGrammarException("task", "SELECT secret", new SQLException("no such column")));
        mvc.perform(get("/auth/me")).andExpect(status().isInternalServerError())
                .andExpect(content().json(body(ErrorCodes.ERROR_CODE_DATABASE), true));
    }

    @Test
    void unavailableDatabaseInTransactionIsADatabaseError() throws Exception {
        when(authService.resolveAuthenticatedUser(any())).thenThrow(new CannotCreateTransactionException("db down"));
        mvc.perform(get("/auth/me")).andExpect(status().isInternalServerError())
                .andExpect(content().json(body(ErrorCodes.ERROR_CODE_DATABASE), true));
    }

    @Test
    void unexpectedErrorDoesNotLeakDetails() throws Exception {
        when(authService.resolveAuthenticatedUser(any())).thenThrow(new IllegalStateException("internal detail"));
        mvc.perform(get("/auth/me")).andExpect(status().isInternalServerError())
                .andExpect(content().json(body(ErrorCodes.ERROR_CODE_INTERNAL), true));
    }

    @Test
    void stateChangingEndpointsRejectGet() throws Exception {
        for (String path : new String[]{"/auth/register", "/auth/login", "/auth/logout"}) {
            mvc.perform(get(path)).andExpect(status().isMethodNotAllowed())
                    .andExpect(content().json(body(ErrorCodes.ERROR_CODE_VALIDATION_FAILED), true));
        }
    }

    private static String body(int errorCode) {
        return "{\"success\":false,\"errorCode\":" + errorCode + "}";
    }
}
