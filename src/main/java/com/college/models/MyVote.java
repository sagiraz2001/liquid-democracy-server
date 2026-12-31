package com.college.models;

/** How the logged-in member's own vote counts. Never holds anything about another member. */
public record MyVote(Status status, VoteChoice choice) {

    /** Delegation will add a value for a vote that is counted through a delegate, without its direction. */
    public enum Status {
        VOTED_DIRECT, NOT_COUNTED
    }

    /** A null choice means that the member has not voted. */
    public static MyVote of(VoteChoice choice) {
        return new MyVote(choice == null ? Status.NOT_COUNTED : Status.VOTED_DIRECT, choice);
    }
}
