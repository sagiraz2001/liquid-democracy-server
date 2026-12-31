package com.college.responses;

import com.college.models.MyVote;
import com.college.models.ProposalStatus;
import com.college.models.ProposalView;
import com.college.models.Tally;

import java.time.Instant;

/** The state after voting or cancelling: the new result and the member's own vote. */
public class VoteResponse extends BasicResponse {
    private final ProposalView view;

    public VoteResponse(ProposalView view) {
        super(true, null);
        this.view = view;
    }

    public long getProposalId() {
        return view.proposal().id();
    }

    public ProposalStatus getStatus() {
        return view.status();
    }

    public Tally getTally() {
        return view.tally();
    }

    public MyVote getMyVote() {
        return view.myVote();
    }

    public Instant getServerTime() {
        return view.serverTime();
    }
}
