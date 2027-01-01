package com.college.models;

import java.time.Instant;

/** The result of a proposal at one moment, for everybody who is watching it. */
public record ProposalResult(Proposal proposal, ProposalOutcome outcome, Instant serverTime) {

    public ProposalStatus status() {
        return ProposalStatus.at(serverTime, proposal.opensAt(), proposal.closesAt());
    }
}
