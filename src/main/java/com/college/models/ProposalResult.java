package com.college.models;

import java.time.Instant;

/** The result of a proposal at one moment. It is the same for every member, so it has no personal vote. */
public record ProposalResult(Proposal proposal, Tally tally, Instant serverTime) {

    public ProposalStatus status() {
        return ProposalStatus.at(serverTime, proposal.opensAt(), proposal.closesAt());
    }
}
