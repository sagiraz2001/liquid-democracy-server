package com.college.controllers;

import com.college.exceptions.ApiException;
import com.college.responses.BasicResponse;
import com.college.utils.ErrorCodes;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** Every 400 of these controllers has a Hebrew message. The global handler answers a malformed body without one. */
@RestControllerAdvice(assignableTypes = {ProposalController.class, DelegationController.class})
@Order(Ordered.HIGHEST_PRECEDENCE)
public class MalformedRequestAdvice {

    private static final String MALFORMED_REQUEST = "הבקשה אינה תקינה.";
    /** Set by Tomcat when it drops a parameter that it cannot decode, such as ?topic=%zz. */
    private static final String DROPPED_PARAMETER = "org.apache.catalina.parameter_parse_failed";

    @ExceptionHandler(HttpMessageNotReadableException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public BasicResponse handleMalformedBody() {
        BasicResponse response = new BasicResponse(false, ErrorCodes.ERROR_CODE_VALIDATION_FAILED);
        response.setMessage(MALFORMED_REQUEST);
        return response;
    }

    /** Otherwise a broken filter would look like no filter, and everything would be returned. */
    static void requireReadableParameters(HttpServletRequest request) {
        if (request.getAttribute(DROPPED_PARAMETER) != null) {
            throw new ApiException(ErrorCodes.ERROR_CODE_VALIDATION_FAILED, MALFORMED_REQUEST);
        }
    }
}
