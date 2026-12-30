package com.college.requests;

public record LoginRequest(String email, String password, String captchaToken) {

    // Spring can log request bodies at debug level, so secrets are left out.
    @Override
    public String toString() {
        return "LoginRequest[hidden]";
    }
}
