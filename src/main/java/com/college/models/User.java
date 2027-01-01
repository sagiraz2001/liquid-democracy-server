package com.college.models;

/** Deliberately has no password hash, so it cannot leak through code that handles a user. */
public record User(long id, String email, String fullName, String department, String scope) {

    /** Members of the simulation and of the 4-member scenario have another scope, and never take part here. */
    public boolean isInCommunity() {
        return "COMMUNITY".equals(scope);
    }
}
