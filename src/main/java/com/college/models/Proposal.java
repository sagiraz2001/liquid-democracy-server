package com.college.models;

import java.time.Instant;

/** A published proposal with its creator's public details. Deliberately has no email. */
public record Proposal(long id, String title, String description, ProposalTopic topic, long createdBy,
                       String createdByName, String createdByDepartment, Instant opensAt, Instant closesAt,
                       Instant createdAt) {
}
