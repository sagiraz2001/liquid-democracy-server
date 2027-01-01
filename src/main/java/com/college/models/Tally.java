package com.college.models;

/**
 * The result of one proposal. A total is the direct votes plus the votes that reach them through delegates.
 * forTotal + againstTotal + notCounted is always eligibleVoters.
 */
public record Tally(int forDirect, int forTotal, int againstDirect, int againstTotal, int notCounted,
                    int eligibleVoters, boolean isFinal) {
}
