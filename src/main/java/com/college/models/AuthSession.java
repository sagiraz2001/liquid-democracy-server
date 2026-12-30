package com.college.models;

/** A new session. The raw token exists only here and in the browser cookie; the DB stores its hash. */
public record AuthSession(User user, String rawToken, long maxAgeSeconds) {

    @Override
    public String toString() {
        return "AuthSession[userId=" + user.id() + "]";
    }
}
