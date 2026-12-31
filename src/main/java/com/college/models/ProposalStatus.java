package com.college.models;

import java.time.Instant;

/**
 * Computed from the server clock and never stored, because a stored status would be wrong until something
 * updated it. ProposalRepository has the same rule in SQL, for filtering and sorting.
 */
public enum ProposalStatus {
    SCHEDULED, OPEN, CLOSED;

    /** The opening moment is already open, and the closing moment is already closed. */
    public static ProposalStatus at(Instant now, Instant opensAt, Instant closesAt) {
        if (now.isBefore(opensAt)) {
            return SCHEDULED;
        }
        return now.isBefore(closesAt) ? OPEN : CLOSED;
    }
}
