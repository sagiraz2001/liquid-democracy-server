package com.college.responses;

import com.college.models.Member;

/** Somebody who can be chosen. wouldCreateCycle is a warning before the click; the server always checks again. */
public record CandidateDto(long id, String fullName, String department, String email, boolean isCurrentDelegate,
                           boolean wouldCreateCycle) {

    public static CandidateDto from(Member member, boolean isCurrentDelegate, boolean wouldCreateCycle) {
        return new CandidateDto(member.id(), member.fullName(), member.department(), member.email(),
                isCurrentDelegate, wouldCreateCycle);
    }
}
