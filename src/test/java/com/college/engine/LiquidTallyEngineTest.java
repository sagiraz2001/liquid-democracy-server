package com.college.engine;

import com.college.models.Member;
import com.college.models.MyVote;
import com.college.models.MyVote.NotCountedReason;
import com.college.models.MyVote.Role;
import com.college.models.MyVote.Status;
import com.college.models.Tally;
import com.college.models.VoteChoice;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.LongStream;

import static com.college.models.VoteChoice.AGAINST;
import static com.college.models.VoteChoice.FOR;
import static org.assertj.core.api.Assertions.assertThat;

/** The counting rules alone: no database and no Spring. */
class LiquidTallyEngineTest {

    private static final long DANNY = 1;
    private static final long NOA = 2;
    private static final long OMER = 3;
    private static final long YAEL = 4;

    private final Map<Long, VoteChoice> votes = new HashMap<>();
    private final Map<Long, Long> delegations = new HashMap<>();
    private Set<Long> eligible = Set.of(DANNY, NOA, OMER, YAEL);

    @Test
    void aVoteTravelsThroughAChain() {
        eligible = Set.of(NOA, OMER, YAEL);
        delegations.putAll(Map.of(NOA, OMER, OMER, YAEL));
        votes.put(YAEL, FOR);
        assertTally(1, 3, 0, 0, 0);
        assertDelegated(NOA, FOR, false, "2 YOU", "3 FORWARDED", "4 DECIDED FOR");
        assertDelegated(OMER, FOR, false, "3 YOU", "4 DECIDED FOR");
        assertDirect(YAEL, FOR, false, "4 YOU FOR");
    }

    @Test
    void aPersonalVoteInTheMiddleStopsTheChain() {
        eligible = Set.of(NOA, OMER, YAEL);
        delegations.putAll(Map.of(NOA, OMER, OMER, YAEL));
        votes.put(YAEL, FOR);
        votes.put(OMER, AGAINST);
        assertTally(1, 1, 1, 2, 0);
        assertDelegated(NOA, AGAINST, true, "2 YOU", "3 DECIDED AGAINST", "4 BYPASSED");
        assertDirect(OMER, AGAINST, true, "3 YOU AGAINST", "4 BYPASSED");
    }

    @Test
    void cancellingAPersonalVoteRestoresTheDelegation() {
        eligible = Set.of(NOA, OMER);
        delegations.put(NOA, OMER);
        votes.put(OMER, AGAINST);
        assertDelegated(NOA, AGAINST, false, "2 YOU", "3 DECIDED AGAINST");
        votes.put(NOA, FOR);
        assertTally(1, 1, 1, 1, 0);
        assertDirect(NOA, FOR, true, "2 YOU FOR", "3 BYPASSED"); // Omer's choice is not shown
        votes.remove(NOA);
        assertTally(0, 0, 1, 2, 0);
        assertDelegated(NOA, AGAINST, false, "2 YOU", "3 DECIDED AGAINST");
    }

    @Test
    void aChainWithoutAVoteIsNotCountedAndSaysWhy() {
        delegations.putAll(Map.of(NOA, OMER, OMER, YAEL));
        assertTally(0, 0, 0, 0, 4);
        assertNotCounted(NOA, NotCountedReason.CHAIN_NOT_VOTED, "2 YOU", "3 NOT_VOTED", "4 NOT_VOTED");
        assertNotCounted(OMER, NotCountedReason.CHAIN_NOT_VOTED, "3 YOU", "4 NOT_VOTED");
        assertNotCounted(YAEL, NotCountedReason.NO_DELEGATE, "4 YOU");
        assertNotCounted(DANNY, NotCountedReason.NO_DELEGATE, "1 YOU");
    }

    /** The table of the assignment, step by step. */
    @Test
    void theFourMemberScenario() {
        delegations.putAll(Map.of(NOA, OMER, OMER, YAEL));
        votes.put(DANNY, AGAINST);
        assertTally(0, 0, 1, 1, 3);
        votes.put(YAEL, FOR);
        assertTally(1, 3, 1, 1, 0);
        votes.put(OMER, AGAINST);
        assertTally(1, 1, 2, 3, 0);
        votes.put(NOA, FOR);
        assertTally(2, 2, 2, 2, 0);
        votes.remove(NOA);
        assertTally(1, 1, 2, 3, 0);
    }

    @Test
    void peopleWhoAreNotEligibleNeitherCountNorForward() {
        eligible = Set.of(NOA, OMER);
        delegations.putAll(Map.of(NOA, YAEL, YAEL, OMER, OMER, DANNY));
        votes.putAll(Map.of(YAEL, FOR, OMER, FOR, DANNY, AGAINST));
        assertTally(1, 1, 0, 0, 1);
        assertNotCounted(NOA, NotCountedReason.NO_DELEGATE, "2 YOU");
        assertDirect(OMER, FOR, false, "3 YOU FOR"); // There is nobody eligible to skip
        assertThat(engineResult().voteOf(YAEL)).isNull();
    }

    /** The server never stores a cycle. If somebody edits the table by hand, counting must still end. */
    @Test
    @Timeout(5)
    void aCorruptCycleCannotHangTheCount() {
        delegations.putAll(Map.of(DANNY, NOA, NOA, OMER, OMER, YAEL, YAEL, NOA));
        assertTally(0, 0, 0, 0, 4);
        assertNotCounted(DANNY, NotCountedReason.CHAIN_NOT_VOTED, "1 YOU", "2 NOT_VOTED", "3 NOT_VOTED", "4 NOT_VOTED");
        votes.put(OMER, FOR);
        assertTally(1, 4, 0, 0, 0);
        assertDirect(OMER, FOR, true, "3 YOU FOR", "4 BYPASSED", "2 BYPASSED");
    }

    @Test
    void anEmptyCommunityHasAnEmptyResult() {
        eligible = Set.of();
        assertTally(0, 0, 0, 0, 0);
    }

    @Test
    @Timeout(5)
    void deepChainsAndWideTreesAreCountedExactly() {
        int depth = 100_000; // Recursion would fail long before this
        eligible = LongStream.rangeClosed(1, 2L * depth).boxed().collect(Collectors.toSet());
        for (long id = 1; id < depth; id++) {
            delegations.put(id, id + 1);
        }
        for (long id = depth + 1; id <= 2L * depth; id++) {
            delegations.put(id, id / 2); // A tree whose branches join the chain at many points
        }
        votes.put((long) depth, FOR);
        assertTally(1, 2 * depth, 0, 0, 0);
        votes.put(500L, AGAINST);
        assertTally(1, 2 * depth - 500, 1, 500, 0); // Members 1 to 500: the tree joins the chain much later
        assertThat(engineResult().voteOf(1).path()).hasSize(501);
    }

    /** Compares random situations with a slow calculation that follows every member separately. */
    @Test
    void randomSituationsMatchASimpleCalculation() {
        Random random = new Random(4);
        for (int round = 0; round < 2_000; round++) {
            int size = 1 + random.nextInt(12);
            eligible = LongStream.rangeClosed(1, size).filter(id -> random.nextInt(8) > 0).boxed().collect(Collectors.toSet());
            votes.clear();
            delegations.clear();
            for (long id = 1; id <= size; id++) {
                if (random.nextInt(3) == 0) {
                    votes.put(id, random.nextBoolean() ? FOR : AGAINST);
                }
                if (id < size && random.nextInt(4) > 0) {
                    delegations.put(id, id + 1 + random.nextInt((int) (size - id))); // Always upwards: no cycles
                }
            }
            int[] totals = new int[3];
            for (long id : eligible) {
                long end = ends(id);
                int side = end == 0 ? 2 : votes.get(end) == FOR ? 0 : 1;
                totals[side]++;
                VoteChoice choice = end == 0 ? null : votes.get(end);
                assertThat(engineResult().voteOf(id).choice()).isEqualTo(choice);
            }
            int directFor = (int) eligible.stream().filter(id -> votes.get(id) == FOR).count();
            int directAgainst = (int) eligible.stream().filter(id -> votes.get(id) == AGAINST).count();
            assertTally(directFor, totals[0], directAgainst, totals[1], totals[2]);
        }
    }

    /** The member whose vote decides, or 0. */
    private long ends(long id) {
        long current = id;
        while (eligible.contains(current)) {
            if (votes.containsKey(current)) {
                return current;
            }
            current = delegations.getOrDefault(current, 0L);
        }
        return 0;
    }

    private LiquidResult engineResult() {
        List<Member> members = eligible.stream()
                .map(id -> new Member(id, "member " + id, null, id + "@test.invalid", Instant.EPOCH)).toList();
        return LiquidTallyEngine.resolve(members, votes, delegations);
    }

    private void assertTally(int forDirect, int forTotal, int againstDirect, int againstTotal, int notCounted) {
        Tally tally = engineResult().tally();
        assertThat(tally).isEqualTo(new Tally(forDirect, forTotal, againstDirect, againstTotal, notCounted,
                eligible.size(), false));
        assertThat(tally.forTotal() + tally.againstTotal() + tally.notCounted()).isEqualTo(tally.eligibleVoters());
        assertThat(tally.forTotal()).isGreaterThanOrEqualTo(tally.forDirect());
        assertThat(tally.againstTotal()).isGreaterThanOrEqualTo(tally.againstDirect());
    }

    private void assertDirect(long user, VoteChoice choice, boolean overrode, String... path) {
        assertResolution(user, Status.VOTED_DIRECT, choice, overrode, null, false, path);
    }

    private void assertDelegated(long user, VoteChoice choice, boolean stoppedByOverride, String... path) {
        assertResolution(user, Status.VOTED_DELEGATED, choice, false, null, stoppedByOverride, path);
    }

    private void assertNotCounted(long user, NotCountedReason reason, String... path) {
        assertResolution(user, Status.NOT_COUNTED, null, false, reason, false, path);
    }

    private void assertResolution(long user, Status status, VoteChoice choice, boolean overrode,
                                  NotCountedReason reason, boolean stoppedByOverride, String... path) {
        MyVote resolution = engineResult().voteOf(user);
        assertThat(resolution.wasEligible()).isTrue();
        assertThat(resolution.status()).isEqualTo(status);
        assertThat(resolution.choice()).isEqualTo(choice);
        assertThat(resolution.overrodeDelegation()).isEqualTo(overrode);
        assertThat(resolution.notCountedReason()).isEqualTo(reason);
        assertThat(resolution.stoppedByOverride()).isEqualTo(stoppedByOverride);
        assertThat(resolution.path().stream().map(step -> step.userId() + " " + step.role()
                + (step.choice() == null ? "" : " " + step.choice())).toList()).containsExactly(path);
        assertThat(resolution.path().get(0).role()).isEqualTo(Role.YOU);
        assertThat(new HashSet<>(resolution.path())).hasSameSizeAs(List.copyOf(resolution.path()));
    }
}
