package com.college.services;

public interface CaptchaVerifier {

    /** Returns true only if the provider confirmed the one-time token for this action. */
    boolean verify(String captchaToken, String expectedAction);
}
