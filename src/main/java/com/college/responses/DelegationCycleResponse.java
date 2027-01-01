package com.college.responses;

import com.college.exceptions.DelegationCycleException;

import java.util.List;

/** A refused choice, with the cycle it would have closed. Names only: an email is not needed to explain it. */
public class DelegationCycleResponse extends BasicResponse {
    private final List<CycleMember> cyclePath;

    public DelegationCycleResponse(DelegationCycleException e) {
        super(false, e.getErrorCode());
        setMessage(e.getClientMessage());
        this.cyclePath = e.getCycle().stream()
                .map(member -> new CycleMember(member.id(), member.fullName(), member.department())).toList();
    }

    public List<CycleMember> getCyclePath() {
        return cyclePath;
    }

    public record CycleMember(long id, String fullName, String department) {
    }
}
