package com.college.exceptions;

import com.college.models.Member;
import com.college.utils.ErrorCodes;

import java.util.List;

/** Carries the cycle that was prevented, so that the user can be told exactly who is on it. */
public class DelegationCycleException extends ApiException {

    private final transient List<Member> cycle;

    public DelegationCycleException(List<Member> cycle) {
        super(ErrorCodes.ERROR_CODE_DELEGATION_CYCLE, "בחירה זו יוצרת מעגל האצלה ולכן אינה אפשרית");
        this.cycle = cycle;
    }

    /** In order, starting and ending with the member who made the choice. */
    public List<Member> getCycle() {
        return cycle;
    }
}
