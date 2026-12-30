package com.college.exceptions;

/** An expected failure. The global handler maps the code to an HTTP status. */
public class ApiException extends RuntimeException {

    private final int errorCode;

    public ApiException(int errorCode) {
        super("API error " + errorCode);
        this.errorCode = errorCode;
    }

    public int getErrorCode() {
        return errorCode;
    }
}
