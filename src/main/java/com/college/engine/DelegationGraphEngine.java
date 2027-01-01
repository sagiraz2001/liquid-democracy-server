package com.college.engine;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Questions about who delegates to whom, without a database and without Spring. A graph is a map from a delegator
 * to their one delegate. Everything is a loop and not recursion, so a very long chain cannot overflow the stack.
 * The stored graph never has a cycle, but every walk still remembers where it was, so it always ends.
 */
public final class DelegationGraphEngine {

    private DelegationGraphEngine() {
    }

    /**
     * Would this choice close a cycle? Every member has at most one delegate, so it is enough to follow the chain
     * of the proposed delegate and see whether it comes back.
     *
     * @return the cycle in order, starting and ending with the delegator, or an empty list when the choice is allowed
     */
    public static List<Long> detectCycle(long delegatorId, long proposedDelegateId, Map<Long, Long> delegations) {
        List<Long> walked = new ArrayList<>();
        walked.add(delegatorId);
        Set<Long> visited = new HashSet<>();
        for (Long current = proposedDelegateId; current != null && visited.add(current); current = delegations.get(current)) {
            walked.add(current);
            if (current == delegatorId) {
                return walked;
            }
        }
        return List.of();
    }

    /** The delegate, the delegate's delegate, and so on. */
    public static List<Long> outgoingChain(long userId, Map<Long, Long> delegations) {
        Set<Long> chain = new LinkedHashSet<>();
        Long current = delegations.get(userId);
        while (current != null && current != userId && chain.add(current)) {
            current = delegations.get(current);
        }
        return List.copyOf(chain);
    }

    public static IncomingPower incomingPower(long userId, Map<Long, Long> delegations) {
        return incomingPowers(List.of(userId), delegations).get(userId);
    }

    /** Turns the graph around once for all of them, and then visits every member behind each user once. */
    public static Map<Long, IncomingPower> incomingPowers(Collection<Long> userIds, Map<Long, Long> delegations) {
        Map<Long, List<Long>> delegatorsOf = new HashMap<>();
        delegations.forEach((delegator, delegate) ->
                delegatorsOf.computeIfAbsent(delegate, id -> new ArrayList<>()).add(delegator));
        Map<Long, IncomingPower> powers = new HashMap<>();
        userIds.forEach(userId -> powers.put(userId, powerOf(userId, delegatorsOf)));
        return powers;
    }

    private static IncomingPower powerOf(Long userId, Map<Long, List<Long>> delegatorsOf) {
        Set<Long> visited = new HashSet<>();
        visited.add(userId);
        Map<Long, Integer> behindEachDirectDelegator = new HashMap<>();
        for (Long direct : delegatorsOf.getOrDefault(userId, List.of())) {
            if (!visited.add(direct)) {
                continue;
            }
            int behind = 0;
            Deque<Long> waiting = new ArrayDeque<>(List.of(direct));
            while (!waiting.isEmpty()) {
                for (Long delegator : delegatorsOf.getOrDefault(waiting.pop(), List.of())) {
                    if (visited.add(delegator)) {
                        behind++;
                        waiting.push(delegator);
                    }
                }
            }
            behindEachDirectDelegator.put(direct, behind);
        }
        visited.remove(userId);
        return new IncomingPower(behindEachDirectDelegator, visited);
    }

    /**
     * @param behindEachDirectDelegator how many more members come through each direct delegator
     * @param cycleRiskUserIds          everybody who delegates to the user, directly or not. These are exactly the
     *                                  members whom the user cannot choose, because that would close a cycle
     */
    public record IncomingPower(Map<Long, Integer> behindEachDirectDelegator, Set<Long> cycleRiskUserIds) {

        public int directCount() {
            return behindEachDirectDelegator.size();
        }

        public int totalDelegatedCount() {
            return cycleRiskUserIds.size();
        }

        /** The user's own vote and everybody behind it, as long as none of them votes personally. */
        public int effectiveVotingPower() {
            return 1 + totalDelegatedCount();
        }
    }
}
