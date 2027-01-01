package com.college.services;

import com.college.engine.LiquidResult;
import com.college.engine.LiquidTallyEngine;
import com.college.models.Community;
import com.college.models.MyVote;
import com.college.models.Proposal;
import com.college.models.ProposalOutcome;
import com.college.models.ProposalStatus;
import com.college.models.Tally;
import com.college.models.VoteChoice;
import com.college.repositories.DelegationRepository;
import com.college.repositories.ProposalRepository;
import com.college.repositories.TallyRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The one source of results: counted while a proposal is open, frozen once it is closed. The list, one proposal,
 * a vote and the live updates all ask here. Do not ask for closed proposals inside a transaction, because freezing
 * needs its own.
 */
@Service
public class TallyService {

    private final TallyRepository tallyRepository;
    private final ProposalRepository proposalRepository;
    private final DelegationRepository delegationRepository;
    private final TransactionTemplate transactionTemplate;
    private final Clock clock;

    public TallyService(TallyRepository tallyRepository, ProposalRepository proposalRepository,
                        DelegationRepository delegationRepository, TransactionTemplate transactionTemplate,
                        Clock clock) {
        this.tallyRepository = tallyRepository;
        this.proposalRepository = proposalRepository;
        this.delegationRepository = delegationRepository;
        this.transactionTemplate = transactionTemplate;
        this.clock = clock;
    }

    /**
     * The result of each proposal by its ID, with the own vote of every viewer. The number of queries does not
     * depend on the number of proposals or viewers.
     */
    public Map<Long, ProposalOutcome> outcomes(List<Proposal> proposals, Collection<Long> viewerIds, Instant now) {
        List<Proposal> closed = new ArrayList<>();
        List<Proposal> notClosed = new ArrayList<>();
        for (Proposal proposal : proposals) {
            boolean isClosed = ProposalStatus.at(now, proposal.opensAt(), proposal.closesAt()) == ProposalStatus.CLOSED;
            (isClosed ? closed : notClosed).add(proposal);
        }
        Map<Long, ProposalOutcome> outcomes = new HashMap<>();
        if (!closed.isEmpty()) {
            outcomes.putAll(frozen(closed, viewerIds, now));
        }
        if (!notClosed.isEmpty()) {
            Community community = delegationRepository.loadCommunity();
            count(notClosed, community).forEach((id, result) -> {
                Map<Long, MyVote> votes = new HashMap<>();
                viewerIds.forEach(viewer -> votes.put(viewer, voteOf(viewer, result, community)));
                outcomes.put(id, new ProposalOutcome(result.tally(), votes));
            });
        }
        return outcomes;
    }

    private Map<Long, ProposalOutcome> frozen(List<Proposal> closed, Collection<Long> viewerIds, Instant now) {
        List<Long> ids = ids(closed);
        Map<Long, Tally> tallies = tallyRepository.findFinal(ids);
        List<Proposal> notFrozen = closed.stream().filter(proposal -> !tallies.containsKey(proposal.id())).toList();
        if (!notFrozen.isEmpty()) { // Closed since anyone last looked
            transactionTemplate.executeWithoutResult(status -> {
                delegationRepository.lock();
                freeze(notFrozen, now);
            });
            tallies.putAll(tallyRepository.findFinal(ids(notFrozen)));
        }
        Map<Long, Map<Long, MyVote>> votes = tallyRepository.findFinalVotes(ids, viewerIds);
        Map<Long, ProposalOutcome> outcomes = new HashMap<>();
        tallies.forEach((id, tally) -> outcomes.put(id, new ProposalOutcome(tally, votes.getOrDefault(id, Map.of()))));
        return outcomes;
    }

    /**
     * Must run inside the transaction of every delegation change, under the delegation lock and before the change,
     * so that the change cannot reach a proposal that is already closed. Freezing takes time, and another proposal
     * can close meanwhile, so it looks again until there is nothing left to freeze.
     *
     * @return the moment at which every closed proposal was frozen. The change counts from this moment
     */
    Instant freezeClosed() {
        while (true) {
            Instant now = clock.instant();
            List<Proposal> notFrozen = proposalRepository.findClosedWithoutResult(now);
            if (notFrozen.isEmpty()) {
                return now;
            }
            freeze(notFrozen, now);
        }
    }

    /**
     * Two locks make the result exact. The caller's delegation lock waits for delegation changes, and the lock on
     * the proposals waits for votes, that were accepted before the closing time but are not committed yet. Counting
     * is a separate statement after both, so it sees them. Later ones are refused by the clock, or freeze first.
     */
    private void freeze(List<Proposal> closed, Instant now) {
        proposalRepository.lockForFreezing(ids(closed));
        Map<Long, Tally> frozenMeanwhile = tallyRepository.findFinal(ids(closed));
        List<Proposal> remaining = closed.stream().filter(proposal -> !frozenMeanwhile.containsKey(proposal.id())).toList();
        if (!remaining.isEmpty()) {
            tallyRepository.saveFinal(count(remaining, delegationRepository.loadCommunity()), now);
        }
    }

    private Map<Long, LiquidResult> count(List<Proposal> proposals, Community community) {
        Map<Long, Map<Long, VoteChoice>> votes = tallyRepository.findVotes(ids(proposals));
        Map<Long, LiquidResult> results = new HashMap<>();
        for (Proposal proposal : proposals) {
            results.put(proposal.id(), LiquidTallyEngine.resolve(community.eligibleFor(proposal),
                    votes.getOrDefault(proposal.id(), Map.of()), community.delegations()));
        }
        return results;
    }

    private static MyVote voteOf(long viewerId, LiquidResult result, Community community) {
        MyVote vote = result.voteOf(viewerId);
        if (vote != null) {
            return vote;
        }
        return community.members().containsKey(viewerId) ? MyVote.registeredAfterClose() : MyVote.ofOutsider();
    }

    private static List<Long> ids(List<Proposal> proposals) {
        return proposals.stream().map(Proposal::id).toList();
    }
}
