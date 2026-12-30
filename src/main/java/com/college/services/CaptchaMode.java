package com.college.services;

/** Value of recaptcha.mode. */
public enum CaptchaMode {
    /** Full verification when a secret key exists; otherwise a logged fallback that skips Google. */
    AUTO,
    /** Always full verification: without a secret key every request is rejected. */
    STRICT,
    /** Never calls Google. For automated tests. */
    DISABLED
}
