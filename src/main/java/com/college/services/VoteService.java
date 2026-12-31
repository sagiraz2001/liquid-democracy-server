package com.college.services;

import com.college.exceptions.ApiException;
import com.college.models.Proposal;
import com.college.models.ProposalStatus;
import com.college.models.ProposalView;
import com.college.models.User;
import com.college.models.VoteChoice;
import com.college.repositories.ProposalRepository;
import com.college.repositories.VoteRepository;
import com.college.requests.VoteRequest;
import com.college.utils.ErrorCodes;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Instant;
import java.util.function.Consumer;

/** Personal votes. The voter is always the authenticated user, and only the server clock decides if voting is open. */
@Service
public class VoteService {

    private static final String COMMUNITY = "COMMUNITY";

    private final ProposalRepository proposalRepository;
    private final VoteRepository voteRepository;
    private final ProposalService proposalService;
    private final ProposalStreamService streamService;
    private final IpRateLimiter rateLimiter;
    private final TransactionTemplate transactionTemplate;
    private final Clock clock;

    public VoteService(ProposalRepository proposalRepository, VoteRepository voteRepository,
                       ProposalService proposalService, ProposalStreamService streamService,
                       IpRateLimiter rateLimiter, TransactionTemplate transactionTemplate, Clock clock) {
        this.proposalRepository = proposalRepository;
        this.voteRepository = voteRepository;
        this.proposalService = proposalService;
        this.streamService = streamService;
        this.rateLimiter = rateLimiter;
        this.transactionTemplate = transactionTemplate;
        this.clock = clock;
    }

    /**
     * Must run before the session is looked up, so that a flood never reaches the database. A request without a
     * session (null) is refused without a query anyway.
     */
    public void limitRequests(String sessionKey, String clientIp) {
        if (sessionKey != null && !rateLimiter.allowVoteRequest(sessionKey, clientIp)) {
            throw tooManyVotes();
        }
    }

    /** Votes, or replaces the member's earlier vote. */
    public ProposalView vote(User voter, String id, VoteRequest request) {
        limitUser(voter);
        long proposalId = ProposalService.parseId(id);
        VoteChoice choice = ProposalService.parse(VoteChoice.class, request.choice(), "יש לבחור בעד או נגד.");
        return change(voter, proposalId, now -> voteRepository.save(proposalId, voter.id(), choice, now));
    }

    /** Succeeds also when there is no vote to cancel, so a repeated request does no harm. */
    public ProposalView cancel(User voter, String id) {
        limitUser(voter);
        long proposalId = ProposalService.parseId(id);
        return change(voter, proposalId, now -> voteRepository.delete(proposalId, voter.id()));
    }

    private ProposalView change(User voter, long proposalId, Consumer<Instant> change) {
        if (!COMMUNITY.equals(voter.scope())) {
            throw new ApiException(ErrorCodes.ERROR_CODE_NOT_FOUND); // Community proposals do not exist for them
        }
        Proposal proposal = transactionTemplate.execute(status -> {
            Proposal locked = proposalRepository.lockForVoting(proposalId)
                    .orElseThrow(() -> new ApiException(ErrorCodes.ERROR_CODE_NOT_FOUND));
            Instant now = clock.instant(); // Only after waiting for the lock, which may take us past the closing time
            requireOpen(ProposalStatus.at(now, locked.opensAt(), locked.closesAt()));
            change.accept(now);
            return locked;
        });
        streamService.publish(proposalId);
        return proposalService.view(proposal, voter);
    }

    private static void requireOpen(ProposalStatus status) {
        switch (status) {
            case SCHEDULED -> throw new ApiException(ErrorCodes.ERROR_CODE_VOTING_NOT_STARTED, "ההצבעה טרם נפתחה.");
            case CLOSED -> throw new ApiException(ErrorCodes.ERROR_CODE_VOTING_ENDED,
                    "מועד ההצבעה הסתיים ולא ניתן לשנות את הקול.");
            case OPEN -> { }
        }
    }

    private void limitUser(User voter) {
        if (!rateLimiter.allowVote(voter.id())) {
            throw tooManyVotes();
        }
    }

    private static ApiException tooManyVotes() {
        return new ApiException(ErrorCodes.ERROR_CODE_TOO_MANY_VOTES, "יותר מדי שינויי הצבעה. נסו שוב בעוד דקה.");
    }
}
