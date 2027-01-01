package com.college.responses;

import com.college.models.MyVote;
import com.college.models.ProposalResult;
import com.college.models.ProposalStatus;
import com.college.models.Tally;

import java.time.Instant;

/** The data of one live update for one viewer. The result is the same for everybody, and myVote is only theirs. */
public record TallyEvent(long proposalId, ProposalStatus status, Tally tally, MyVote myVote, Instant serverTime) {

    public static TallyEvent of(ProposalResult result, long viewerId) {
        return new TallyEvent(result.proposal().id(), result.status(), result.outcome().tally(),
                result.outcome().votesByViewer().get(viewerId), result.serverTime());
    }
}
