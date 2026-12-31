package com.college.requests;

/** The choice is text, so that the service validates it. The voter is never part of a request. */
public record VoteRequest(String choice) {
}
