package com.college.models;

import java.time.Instant;

/** One proposal as one member sees it, and the server time at which it was read. */
public record ProposalView(Proposal proposal, Tally tally, MyVote myVote, Instant serverTime) {

    public ProposalStatus status() {
        return ProposalStatus.at(serverTime, proposal.opensAt(), proposal.closesAt());
    }
}
