package com.college.utils;

/** Values are part of docs/api-contract.md: never reuse or renumber a published code. */
public final class ErrorCodes {

    public static final int ERROR_CODE_DATABASE = 1;
    public static final int ERROR_CODE_WRONG_SCHEMA = 2;
    public static final int ERROR_CODE_VALIDATION_FAILED = 3;
    public static final int ERROR_CODE_EMAIL_TAKEN = 4;
    public static final int ERROR_CODE_INVALID_CREDENTIALS = 5;
    public static final int ERROR_CODE_CAPTCHA_FAILED = 6;
    public static final int ERROR_CODE_TOO_MANY_ATTEMPTS = 7;
    public static final int ERROR_CODE_INVALID_TOKEN = 8;
    public static final int ERROR_CODE_NOT_FOUND = 9;
    public static final int ERROR_CODE_INTERNAL = 10;
    public static final int ERROR_CODE_VOTING_NOT_STARTED = 11;
    public static final int ERROR_CODE_VOTING_ENDED = 12;
    public static final int ERROR_CODE_TOO_MANY_VOTES = 13;
    public static final int ERROR_CODE_TOO_MANY_STREAMS = 14;
    public static final int ERROR_CODE_SELF_DELEGATION = 15;
    public static final int ERROR_CODE_DELEGATION_CYCLE = 16;
    public static final int ERROR_CODE_DELEGATE_NOT_FOUND = 17;
    public static final int ERROR_CODE_TOO_MANY_DELEGATIONS = 18;

    private ErrorCodes() {
    }
}
