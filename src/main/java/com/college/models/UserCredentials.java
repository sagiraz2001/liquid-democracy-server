package com.college.models;

/** Used only to verify a login. Never return it from a controller. */
public record UserCredentials(User user, String passwordHash) {

    @Override
    public String toString() {
        return "UserCredentials[userId=" + user.id() + "]";
    }
}
