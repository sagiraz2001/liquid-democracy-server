package com.college.models;

import java.util.Map;

/** The result of one proposal, and the own vote of each member who is looking at it. */
public record ProposalOutcome(Tally tally, Map<Long, MyVote> votesByViewer) {
}
