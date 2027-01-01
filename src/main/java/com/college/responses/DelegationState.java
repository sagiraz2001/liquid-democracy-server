package com.college.responses;

import com.college.models.Member;

import java.time.Instant;
import java.util.List;

/**
 * One member's own delegations: the delegate (or null), the whole chain behind the delegate, and who delegates to
 * the member. It is the data of a live update and the content of DelegationResponse. Never send it to anybody else.
 */
public record DelegationState(ContactDto delegate, List<ContactDto> outgoingChain, Incoming incoming,
                              Instant serverTime) {

    public record Incoming(int directCount, int totalDelegatedCount, int effectiveVotingPower,
                           List<DirectDelegator> directDelegators) {
    }

    /** transitiveBehindCount: how many more members come through this one. Their names are not listed. */
    public record DirectDelegator(long id, String fullName, String department, String email, int transitiveBehindCount) {

        public static DirectDelegator from(Member member, int transitiveBehindCount) {
            return new DirectDelegator(member.id(), member.fullName(), member.department(), member.email(),
                    transitiveBehindCount);
        }
    }
}
