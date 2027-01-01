package com.college.engine;

import com.college.models.Member;
import com.college.models.Tally;
import com.college.models.VoteChoice;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The one place where votes are counted, without a database and without Spring. A personal vote always wins.
 * Without one, a member's vote goes to the first person in their chain who voted personally.
 */
public final class LiquidTallyEngine {

    private LiquidTallyEngine() {
    }

    /**
     * Votes and delegations of people who are not eligible are ignored.
     * <p>
     * O(V): every member is walked over once. When a walk reaches a member whose result is known, it stops, and
     * everybody on the way gets the same result.
     */
    public static LiquidResult resolve(Collection<Member> eligibleUsers, Map<Long, VoteChoice> directVotes,
                                       Map<Long, Long> delegations) {
        Map<Long, Member> eligible = new HashMap<>();
        eligibleUsers.forEach(member -> eligible.put(member.id(), member));
        Map<Long, Long> deciders = new HashMap<>(); // For members without a personal vote. Null: nobody decides
        List<Long> walked = new ArrayList<>();
        for (Long start : eligible.keySet()) {
            Long current = start;
            while (eligible.containsKey(current) && !directVotes.containsKey(current) && !deciders.containsKey(current)) {
                deciders.put(current, null); // Known to be on this walk, so even a corrupt cycle ends here
                walked.add(current);
                current = delegations.get(current);
            }
            boolean isVoter = eligible.containsKey(current) && directVotes.containsKey(current);
            Long decider = isVoter ? current : deciders.get(current);
            walked.forEach(member -> deciders.put(member, decider));
            walked.clear();
        }
        return new LiquidResult(count(eligible, directVotes, deciders), eligible, directVotes, delegations, deciders);
    }

    private static Tally count(Map<Long, Member> eligible, Map<Long, VoteChoice> directVotes, Map<Long, Long> deciders) {
        int forDirect = 0;
        int forTotal = 0;
        int againstDirect = 0;
        int againstTotal = 0;
        for (Long member : eligible.keySet()) {
            boolean isDirect = directVotes.containsKey(member);
            Long decider = isDirect ? member : deciders.get(member);
            VoteChoice choice = decider == null ? null : directVotes.get(decider);
            if (choice == VoteChoice.FOR) {
                forTotal++;
                forDirect += isDirect ? 1 : 0;
            } else if (choice == VoteChoice.AGAINST) {
                againstTotal++;
                againstDirect += isDirect ? 1 : 0;
            }
        }
        return new Tally(forDirect, forTotal, againstDirect, againstTotal, eligible.size() - forTotal - againstTotal,
                eligible.size(), false);
    }
}
