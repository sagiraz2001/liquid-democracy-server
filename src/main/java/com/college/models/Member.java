package com.college.models;

import java.time.Instant;

/** A community member as the delegation rules see one. The email is only for the owner's own delegation pages. */
public record Member(long id, String fullName, String department, String email, Instant registeredAt) {
}
