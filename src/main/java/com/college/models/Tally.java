package com.college.models;

/**
 * The result of one proposal. A total is the direct votes plus the votes that reach them through delegates;
 * until delegation exists, both numbers are equal. forTotal + againstTotal + notCounted is always eligibleVoters.
 */
public record Tally(int forDirect, int forTotal, int againstDirect, int againstTotal, int notCounted,
                    int eligibleVoters, boolean isFinal) {

    public static Tally ofDirectVotes(int votesFor, int votesAgainst, int eligibleVoters) {
        return new Tally(votesFor, votesFor, votesAgainst, votesAgainst,
                Math.max(0, eligibleVoters - votesFor - votesAgainst), eligibleVoters, false);
    }
}
