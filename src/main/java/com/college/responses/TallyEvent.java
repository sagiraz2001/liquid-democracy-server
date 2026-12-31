package com.college.responses;

import com.college.models.ProposalResult;
import com.college.models.ProposalStatus;
import com.college.models.Tally;

import java.time.Instant;

/** The data of one live update. It goes to many members at once, so it must never hold anything personal. */
public record TallyEvent(long proposalId, ProposalStatus status, Tally tally, Instant serverTime) {

    public static TallyEvent from(ProposalResult result) {
        return new TallyEvent(result.proposal().id(), result.status(), result.tally(), result.serverTime());
    }
}
