package com.college.models;

import java.util.List;

/**
 * How one member's vote counts in one proposal, and the path it takes ("המסלול של הקול שלי"). It is shown only to
 * that member. The path names the people on it and the choice that decided, but never an email address, and never
 * the choice of somebody who was skipped.
 */
public record MyVote(Status status, VoteChoice choice, boolean wasEligible, boolean overrodeDelegation,
                     NotCountedReason notCountedReason, boolean stoppedByOverride, List<Step> path) {

    public enum Status {
        VOTED_DIRECT, VOTED_DELEGATED, NOT_COUNTED
    }

    public enum NotCountedReason {
        NO_DELEGATE, CHAIN_NOT_VOTED, REGISTERED_AFTER_CLOSE
    }

    /** YOU is always the first step. DECIDED is the member whose personal vote counts for everybody before them. */
    public enum Role {
        YOU, FORWARDED, DECIDED, NOT_VOTED, BYPASSED
    }

    public record Step(long userId, String fullName, String department, Role role, VoteChoice choice) {
    }

    /** The details follow from the status and the path, so a live vote and a stored one are always explained alike. */
    public static MyVote of(Status status, VoteChoice choice, boolean overrodeDelegation, List<Step> path) {
        NotCountedReason reason = null;
        if (status == Status.NOT_COUNTED) {
            reason = path.size() > 1 ? NotCountedReason.CHAIN_NOT_VOTED : NotCountedReason.NO_DELEGATE;
        }
        boolean stoppedByOverride = status == Status.VOTED_DELEGATED
                && path.get(path.size() - 1).role() == Role.BYPASSED;
        return new MyVote(status, choice, true, overrodeDelegation, reason, stoppedByOverride, path);
    }

    public static MyVote registeredAfterClose() {
        return new MyVote(Status.NOT_COUNTED, null, false, false, NotCountedReason.REGISTERED_AFTER_CLOSE, false, List.of());
    }

    /** A member of another scope, who can only look. */
    public static MyVote ofOutsider() {
        return new MyVote(Status.NOT_COUNTED, null, false, false, null, false, List.of());
    }
}
