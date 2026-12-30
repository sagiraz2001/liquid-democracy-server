package com.college.exceptions;

/** An expected failure. The global handler maps the code to an HTTP status. */
public class ApiException extends RuntimeException {

    private final int errorCode;
    private final String clientMessage;

    public ApiException(int errorCode) {
        this(errorCode, null);
    }

    /** clientMessage is sent to the user, so it must never contain input values or internal details. */
    public ApiException(int errorCode, String clientMessage) {
        super("API error " + errorCode);
        this.errorCode = errorCode;
        this.clientMessage = clientMessage;
    }

    public int getErrorCode() {
        return errorCode;
    }

    public String getClientMessage() {
        return clientMessage;
    }
}
