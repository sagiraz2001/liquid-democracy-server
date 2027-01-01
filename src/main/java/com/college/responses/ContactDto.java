package com.college.responses;

import com.college.models.Member;

/** With an email, which tells apart members of the same name. Only for the logged-in member's delegation pages. */
public record ContactDto(long id, String fullName, String department, String email) {

    public static ContactDto from(Member member) {
        return new ContactDto(member.id(), member.fullName(), member.department(), member.email());
    }
}
