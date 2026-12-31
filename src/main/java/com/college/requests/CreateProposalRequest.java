package com.college.requests;

/** Topic and times are text, so that the service validates them like every other field. */
public record CreateProposalRequest(String title, String description, String topic, Boolean openNow,
                                    String opensAt, String closesAt) {
}
