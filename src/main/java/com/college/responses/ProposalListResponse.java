package com.college.responses;

import com.college.models.ProposalBoard;
import com.college.models.ProposalCounts;

import java.time.Instant;
import java.util.List;

public class ProposalListResponse extends BasicResponse {
    private final List<ProposalDto> proposals;
    private final ProposalCounts counts;
    private final Instant serverTime;

    public ProposalListResponse(ProposalBoard board, long viewerId) {
        super(true, null);
        this.proposals = board.proposals().stream()
                .map(proposal -> ProposalDto.from(proposal, board.serverTime(), viewerId)).toList();
        this.counts = board.counts();
        this.serverTime = board.serverTime();
    }

    public List<ProposalDto> getProposals() {
        return proposals;
    }

    public ProposalCounts getCounts() {
        return counts;
    }

    public Instant getServerTime() {
        return serverTime;
    }
}
