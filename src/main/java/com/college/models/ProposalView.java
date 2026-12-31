package com.college.models;

import java.time.Instant;

/** One proposal and the server time at which it was read. */
public record ProposalView(Proposal proposal, Instant serverTime) {
}
