package com.college.responses;

import java.time.Instant;
import java.util.List;

public class CandidateListResponse extends BasicResponse {
    private final List<CandidateDto> candidates;
    private final List<String> departments;
    private final Instant serverTime;

    public CandidateListResponse(List<CandidateDto> candidates, List<String> departments, Instant serverTime) {
        super(true, null);
        this.candidates = candidates;
        this.departments = departments;
        this.serverTime = serverTime;
    }

    public List<CandidateDto> getCandidates() {
        return candidates;
    }

    /** Of everybody who can be chosen, whatever the filters are. */
    public List<String> getDepartments() {
        return departments;
    }

    public Instant getServerTime() {
        return serverTime;
    }
}
