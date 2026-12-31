package com.college.responses;

import com.college.models.Proposal;
import com.college.models.ProposalStatus;
import com.college.models.ProposalTopic;

import java.time.Instant;

public record ProposalDto(long id, String title, String description, ProposalTopic topic, ProposalStatus status,
                          String createdByName, String createdByDepartment, boolean isMine,
                          Instant opensAt, Instant closesAt, Instant createdAt) {

    public static ProposalDto from(Proposal proposal, Instant serverTime, long viewerId) {
        return new ProposalDto(proposal.id(), proposal.title(), proposal.description(), proposal.topic(),
                ProposalStatus.at(serverTime, proposal.opensAt(), proposal.closesAt()),
                proposal.createdByName(), proposal.createdByDepartment(), proposal.createdBy() == viewerId,
                proposal.opensAt(), proposal.closesAt(), proposal.createdAt());
    }
}
