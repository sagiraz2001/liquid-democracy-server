package com.college.responses;

import com.college.models.ProposalView;

import java.time.Instant;

public class ProposalResponse extends BasicResponse {
    private final ProposalDto proposal;
    private final Instant serverTime;

    public ProposalResponse(ProposalView view, long viewerId) {
        super(true, null);
        this.proposal = ProposalDto.from(view.proposal(), view.serverTime(), viewerId);
        this.serverTime = view.serverTime();
    }

    public ProposalDto getProposal() {
        return proposal;
    }

    public Instant getServerTime() {
        return serverTime;
    }
}
