package com.college.requests;

public record RegisterRequest(String email, String password, String fullName, String department,
                              String captchaToken) {

    // Spring can log request bodies at debug level, so secrets are left out.
    @Override
    public String toString() {
        return "RegisterRequest[hidden]";
    }
}
