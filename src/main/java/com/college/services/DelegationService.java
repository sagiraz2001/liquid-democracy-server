package com.college.services;

import com.college.engine.DelegationGraphEngine;
import com.college.exceptions.ApiException;
import com.college.exceptions.DelegationCycleException;
import com.college.models.Community;
import com.college.models.User;
import com.college.repositories.DelegationRepository;
import com.college.requests.DelegateRequest;
import com.college.responses.DelegationState;
import com.college.utils.ErrorCodes;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.List;

/**
 * Choosing, replacing and cancelling the one general delegate. The delegator is always the authenticated user.
 * <p>
 * Every change holds one lock from before the delegations are read until the commit. Two simultaneous choices that
 * would close a cycle together are therefore checked one after the other, and the second one sees the first.
 */
@Service
public class DelegationService {

    private final DelegationRepository delegationRepository;
    private final DelegationViewService viewService;
    private final TallyService tallyService;
    private final ProposalStreamService proposalStreams;
    private final DelegationStreamService delegationStreams;
    private final IpRateLimiter rateLimiter;
    private final TransactionTemplate transactionTemplate;

    public DelegationService(DelegationRepository delegationRepository, DelegationViewService viewService,
                             TallyService tallyService, ProposalStreamService proposalStreams,
                             DelegationStreamService delegationStreams, IpRateLimiter rateLimiter,
                             TransactionTemplate transactionTemplate) {
        this.delegationRepository = delegationRepository;
        this.viewService = viewService;
        this.tallyService = tallyService;
        this.proposalStreams = proposalStreams;
        this.delegationStreams = delegationStreams;
        this.rateLimiter = rateLimiter;
        this.transactionTemplate = transactionTemplate;
    }

    /** Like VoteService.limitRequests: runs before the session is looked up, so a flood never reaches the database. */
    public void limitRequests(String sessionKey, String clientIp) {
        if (sessionKey != null && !rateLimiter.allowDelegationRequest(sessionKey, clientIp)) {
            throw tooManyChanges();
        }
    }

    /** Chooses a delegate, or replaces the earlier one. A refused choice leaves the earlier one as it was. */
    public DelegationState choose(User delegator, DelegateRequest request) {
        limitUser(delegator);
        long delegateId = validId(request.delegateId());
        DelegationViewService.requireCommunityMember(delegator);
        if (delegateId == delegator.id()) {
            throw new ApiException(ErrorCodes.ERROR_CODE_SELF_DELEGATION, "לא ניתן לבחור בעצמך כנציג");
        }
        boolean isChanged = Boolean.TRUE.equals(transactionTemplate.execute(status -> {
            delegationRepository.lock();
            Community community = delegationRepository.loadCommunity();
            if (!community.members().containsKey(delegateId)) {
                throw new ApiException(ErrorCodes.ERROR_CODE_DELEGATE_NOT_FOUND, "העובד שנבחר לא נמצא בקהילת AirFlow");
            }
            List<Long> cycle = DelegationGraphEngine.detectCycle(delegator.id(), delegateId, community.delegations());
            if (!cycle.isEmpty()) {
                throw new DelegationCycleException(cycle.stream().map(community.members()::get).toList());
            }
            Long current = community.delegations().get(delegator.id());
            if (current != null && current == delegateId) {
                return false;
            }
            Instant changedAt = tallyService.freezeClosed();
            delegationRepository.save(delegator.id(), delegateId, changedAt);
            return true;
        }));
        return announce(delegator, isChanged);
    }

    /** Succeeds also when there is no delegate, so a repeated request does no harm. */
    public DelegationState cancel(User delegator) {
        limitUser(delegator);
        DelegationViewService.requireCommunityMember(delegator);
        boolean isChanged = Boolean.TRUE.equals(transactionTemplate.execute(status -> {
            delegationRepository.lock();
            tallyService.freezeClosed();
            return delegationRepository.delete(delegator.id());
        }));
        return announce(delegator, isChanged);
    }

    private DelegationState announce(User delegator, boolean isChanged) {
        if (isChanged) {
            proposalStreams.publishAll();
            delegationStreams.publish();
        }
        return viewService.state(delegator);
    }

    /** Only a whole JSON number. Jackson alone would also accept "12" and turn 1.5 into 1. */
    private static long validId(JsonNode value) {
        if (value == null || !value.isIntegralNumber() || !value.canConvertToLong() || value.longValue() < 1) {
            throw new ApiException(ErrorCodes.ERROR_CODE_VALIDATION_FAILED, "יש לבחור נציג מהרשימה.");
        }
        return value.longValue();
    }

    private void limitUser(User delegator) {
        if (!rateLimiter.allowDelegation(delegator.id())) {
            throw tooManyChanges();
        }
    }

    private static ApiException tooManyChanges() {
        return new ApiException(ErrorCodes.ERROR_CODE_TOO_MANY_DELEGATIONS,
                "בוצעו יותר מדי שינויי נציג בדקה האחרונה, נסו שוב בעוד רגע");
    }
}
