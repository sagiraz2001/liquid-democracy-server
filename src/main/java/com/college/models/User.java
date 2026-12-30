package com.college.models;

/** Deliberately has no password hash, so it cannot leak through code that handles a user. */
public record User(long id, String email, String fullName, String department, String dataset) {
}
