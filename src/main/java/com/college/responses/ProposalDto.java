package com.college.responses;

import com.college.models.MyVote;
import com.college.models.Proposal;
import com.college.models.ProposalStatus;
import com.college.models.ProposalTopic;
import com.college.models.ProposalView;
import com.college.models.Tally;

import java.time.Instant;

public record ProposalDto(long id, String title, String description, ProposalTopic topic, ProposalStatus status,
                          String createdByName, String createdByDepartment, boolean isMine,
                          Instant opensAt, Instant closesAt, Instant createdAt, Tally tally, MyVote myVote) {

    public static ProposalDto from(ProposalView view, long viewerId) {
        Proposal proposal = view.proposal();
        return new ProposalDto(proposal.id(), proposal.title(), proposal.description(), proposal.topic(), view.status(),
                proposal.createdByName(), proposal.createdByDepartment(), proposal.createdBy() == viewerId,
                proposal.opensAt(), proposal.closesAt(), proposal.createdAt(), view.tally(), view.myVote());
    }
}
