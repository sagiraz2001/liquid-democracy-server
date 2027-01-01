package com.college.engine;

import com.college.models.Member;
import com.college.models.MyVote;
import com.college.models.MyVote.Role;
import com.college.models.MyVote.Status;
import com.college.models.MyVote.Step;
import com.college.models.Tally;
import com.college.models.VoteChoice;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** The counted result of one proposal. A member's path is built only when it is asked for. */
public final class LiquidResult {

    private final Tally tally;
    private final Map<Long, Member> eligible;
    private final Map<Long, VoteChoice> directVotes;
    private final Map<Long, Long> delegations;
    private final Map<Long, Long> deciders;

    LiquidResult(Tally tally, Map<Long, Member> eligible, Map<Long, VoteChoice> directVotes,
                 Map<Long, Long> delegations, Map<Long, Long> deciders) {
        this.tally = tally;
        this.eligible = eligible;
        this.directVotes = directVotes;
        this.delegations = delegations;
        this.deciders = deciders;
    }

    public Tally tally() {
        return tally;
    }

    public Collection<Long> eligibleUserIds() {
        return eligible.keySet();
    }

    /** How this member's vote counts and why. Null for somebody who is not eligible. */
    public MyVote voteOf(long userId) {
        if (!eligible.containsKey(userId)) {
            return null;
        }
        VoteChoice personalChoice = directVotes.get(userId);
        Long decider = deciders.get(userId);
        List<Step> path = new ArrayList<>();
        path.add(step(userId, Role.YOU, personalChoice));
        boolean isDecided = false;
        for (Long next : chainBehind(userId)) {
            if (personalChoice != null) {
                path.add(step(next, Role.BYPASSED, null)); // For this proposal only; the delegation itself stays
            } else if (decider == null) {
                path.add(step(next, Role.NOT_VOTED, null));
            } else if (isDecided) {
                path.add(step(next, Role.BYPASSED, null)); // Whom the deciding member would have followed
                break;
            } else if (next.equals(decider)) {
                path.add(step(next, Role.DECIDED, directVotes.get(next)));
                isDecided = true;
            } else {
                path.add(step(next, Role.FORWARDED, null));
            }
        }
        if (personalChoice != null) {
            return MyVote.of(Status.VOTED_DIRECT, personalChoice, path.size() > 1, path);
        }
        return decider == null ? MyVote.of(Status.NOT_COUNTED, null, false, path)
                : MyVote.of(Status.VOTED_DELEGATED, directVotes.get(decider), false, path);
    }

    /** The delegates after this member, as far as they are eligible. */
    private List<Long> chainBehind(long userId) {
        List<Long> chain = new ArrayList<>();
        Set<Long> visited = new HashSet<>();
        visited.add(userId);
        for (Long next = delegations.get(userId); eligible.containsKey(next) && visited.add(next); next = delegations.get(next)) {
            chain.add(next);
        }
        return chain;
    }

    private Step step(Long userId, Role role, VoteChoice choice) {
        Member member = eligible.get(userId);
        return new Step(userId, member.fullName(), member.department(), role, choice);
    }
}
