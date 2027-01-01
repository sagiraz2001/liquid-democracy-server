package com.college.responses;

import java.time.Instant;
import java.util.List;

public class DelegationResponse extends BasicResponse {
    private final DelegationState state;

    public DelegationResponse(DelegationState state) {
        super(true, null);
        this.state = state;
    }

    public ContactDto getDelegate() {
        return state.delegate();
    }

    public List<ContactDto> getOutgoingChain() {
        return state.outgoingChain();
    }

    public DelegationState.Incoming getIncoming() {
        return state.incoming();
    }

    public Instant getServerTime() {
        return state.serverTime();
    }
}
