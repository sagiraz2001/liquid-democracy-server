package com.college.models;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/** All members by ID, and everybody's delegate by the delegator's ID, read at one moment. */
public record Community(Map<Long, Member> members, Map<Long, Long> delegations) {

    /**
     * The members who can take part in a proposal: those who registered before its closing time. While it is open
     * that is everyone, and afterwards the group no longer grows.
     */
    public List<Member> eligibleFor(Proposal proposal) {
        return members.values().stream().filter(member -> member.registeredAt().isBefore(proposal.closesAt())).toList();
    }
}
