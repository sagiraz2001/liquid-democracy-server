package com.college.services;

import com.college.models.Proposal;
import com.college.models.ProposalStatus;
import com.college.models.Tally;
import com.college.repositories.ProposalRepository;
import com.college.repositories.TallyRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.ArrayList;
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
    private final TransactionTemplate transactionTemplate;

    public TallyService(TallyRepository tallyRepository, ProposalRepository proposalRepository,
                        TransactionTemplate transactionTemplate) {
        this.tallyRepository = tallyRepository;
        this.proposalRepository = proposalRepository;
        this.transactionTemplate = transactionTemplate;
    }

    /** The results by proposal ID. The number of queries does not depend on the number of proposals. */
    public Map<Long, Tally> tallies(List<Proposal> proposals, Instant now) {
        List<Long> closed = new ArrayList<>();
        List<Long> notClosed = new ArrayList<>();
        for (Proposal proposal : proposals) {
            boolean isClosed = ProposalStatus.at(now, proposal.opensAt(), proposal.closesAt()) == ProposalStatus.CLOSED;
            (isClosed ? closed : notClosed).add(proposal.id());
        }
        Map<Long, Tally> tallies = new HashMap<>();
        if (!closed.isEmpty()) {
            tallies.putAll(tallyRepository.findFinal(closed));
            closed.removeAll(tallies.keySet());
        }
        if (!closed.isEmpty()) { // Closed since anyone last looked
            freeze(closed, now);
            tallies.putAll(tallyRepository.findFinal(closed));
        }
        if (!notClosed.isEmpty()) {
            tallies.putAll(tallyRepository.count(notClosed));
        }
        return tallies;
    }

    /**
     * The lock waits for votes that were accepted before the closing time but are not committed yet. Counting is
     * a separate statement after it, so it sees them. New votes are refused by the clock.
     */
    private void freeze(List<Long> closedIds, Instant now) {
        transactionTemplate.executeWithoutResult(status -> {
            proposalRepository.lockForFreezing(closedIds);
            tallyRepository.saveFinal(tallyRepository.count(closedIds), now);
        });
    }
}
