package com.college.controllers;

import com.college.exceptions.ApiException;
import com.college.exceptions.DelegationCycleException;
import com.college.responses.BasicResponse;
import com.college.responses.DelegationCycleResponse;
import com.college.utils.ErrorCodes;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.transaction.TransactionException;
import org.springframework.web.ErrorResponse;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.io.IOException;

/**
 * Clients receive only an error code, and sometimes a message written for users.
 * Logs contain the exception type, never its message (it may hold SQL).
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger LOGGER = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler(ApiException.class)
    public ResponseEntity<BasicResponse> handleApiError(ApiException e) {
        HttpStatus status = switch (e.getErrorCode()) {
            case ErrorCodes.ERROR_CODE_INVALID_CREDENTIALS, ErrorCodes.ERROR_CODE_INVALID_TOKEN ->
                    HttpStatus.UNAUTHORIZED;
            case ErrorCodes.ERROR_CODE_CAPTCHA_FAILED -> HttpStatus.FORBIDDEN;
            case ErrorCodes.ERROR_CODE_NOT_FOUND, ErrorCodes.ERROR_CODE_DELEGATE_NOT_FOUND -> HttpStatus.NOT_FOUND;
            case ErrorCodes.ERROR_CODE_EMAIL_TAKEN, ErrorCodes.ERROR_CODE_VOTING_NOT_STARTED,
                 ErrorCodes.ERROR_CODE_VOTING_ENDED -> HttpStatus.CONFLICT;
            case ErrorCodes.ERROR_CODE_TOO_MANY_ATTEMPTS, ErrorCodes.ERROR_CODE_TOO_MANY_VOTES,
                 ErrorCodes.ERROR_CODE_TOO_MANY_STREAMS, ErrorCodes.ERROR_CODE_TOO_MANY_DELEGATIONS ->
                    HttpStatus.TOO_MANY_REQUESTS;
            default -> HttpStatus.BAD_REQUEST;
        };
        ResponseEntity<BasicResponse> response = error(status, e.getErrorCode());
        response.getBody().setMessage(e.getClientMessage());
        return response;
    }

    @ExceptionHandler(DelegationCycleException.class)
    @ResponseStatus(HttpStatus.CONFLICT)
    public DelegationCycleResponse handleDelegationCycle(DelegationCycleException e) {
        return new DelegationCycleResponse(e);
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<BasicResponse> handleMalformedBody() {
        return error(HttpStatus.BAD_REQUEST, ErrorCodes.ERROR_CODE_VALIDATION_FAILED);
    }

    @ExceptionHandler({DataAccessException.class, TransactionException.class})
    public ResponseEntity<BasicResponse> handleDatabaseError(Exception e) {
        LOGGER.error("Database error: {}", e.getClass().getSimpleName());
        return error(HttpStatus.INTERNAL_SERVER_ERROR, ErrorCodes.ERROR_CODE_DATABASE);
    }

    /** A viewer of live results who closes the page is not an error, and there is nobody left to answer. */
    @ExceptionHandler(IOException.class)
    public ResponseEntity<BasicResponse> handleBrokenConnection(IOException e, HttpServletResponse response) {
        return response.isCommitted() ? null : handleOther(e);
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<BasicResponse> handleOther(Exception e) {
        // Spring's own request errors (unknown path, wrong method or content type) carry a 4xx status.
        if (e instanceof ErrorResponse springError && springError.getStatusCode().is4xxClientError()) {
            HttpStatusCode status = springError.getStatusCode();
            return error(status, status.value() == HttpStatus.NOT_FOUND.value()
                    ? ErrorCodes.ERROR_CODE_NOT_FOUND : ErrorCodes.ERROR_CODE_VALIDATION_FAILED);
        }
        StackTraceElement[] trace = e.getStackTrace();
        LOGGER.error("Unexpected error: {} at {}", e.getClass().getName(), trace.length > 0 ? trace[0] : "unknown");
        return error(HttpStatus.INTERNAL_SERVER_ERROR, ErrorCodes.ERROR_CODE_INTERNAL);
    }

    /** Always JSON, also for an EventSource, which accepts only text/event-stream. */
    private static ResponseEntity<BasicResponse> error(HttpStatusCode status, int errorCode) {
        return ResponseEntity.status(status).contentType(MediaType.APPLICATION_JSON).body(new BasicResponse(false, errorCode));
    }
}
