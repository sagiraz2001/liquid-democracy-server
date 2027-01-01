package com.college.requests;

import com.fasterxml.jackson.databind.JsonNode;

/** The ID is kept as it was sent, so that the service validates it. The delegator is never part of a request. */
public record DelegateRequest(JsonNode delegateId) {
}
