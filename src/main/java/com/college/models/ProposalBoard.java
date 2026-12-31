package com.college.models;

import java.time.Instant;
import java.util.List;

/** The filtered proposals, counts of all community proposals, and the one moment both were computed for. */
public record ProposalBoard(List<Proposal> proposals, ProposalCounts counts, Instant serverTime) {
}
