package com.college.engine;

import com.college.engine.DelegationGraphEngine.IncomingPower;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.time.Duration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.stream.LongStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

class DelegationGraphEngineTest {

    private static final long A = 1;
    private static final long B = 2;
    private static final long C = 3;
    private static final long D = 4;

    @Test
    void choosingYourselfIsACycleOfOne() {
        assertThat(DelegationGraphEngine.detectCycle(A, A, Map.of())).containsExactly(A, A);
    }

    @Test
    void theExactCycleIsReturnedInOrder() {
        assertThat(DelegationGraphEngine.detectCycle(B, A, Map.of(A, B))).containsExactly(B, A, B);
        Map<Long, Long> chain = Map.of(A, B, B, C, C, D);
        assertThat(DelegationGraphEngine.detectCycle(D, A, chain)).containsExactly(D, A, B, C, D);
        assertThat(DelegationGraphEngine.detectCycle(D, B, chain)).containsExactly(D, B, C, D);
        assertThat(DelegationGraphEngine.detectCycle(C, B, chain)).containsExactly(C, B, C); // C already has a delegate
    }

    @Test
    void harmlessChoicesAreAllowed() {
        Map<Long, Long> chain = Map.of(A, B, B, C);
        assertThat(DelegationGraphEngine.detectCycle(C, D, chain)).isEmpty();
        assertThat(DelegationGraphEngine.detectCycle(D, A, chain)).isEmpty();
        assertThat(DelegationGraphEngine.detectCycle(A, C, chain)).isEmpty(); // Skips B
        assertThat(DelegationGraphEngine.detectCycle(A, B, chain)).isEmpty(); // The same delegate again
    }

    @Test
    void theOutgoingChainIsInOrder() {
        Map<Long, Long> chain = Map.of(A, B, B, C);
        assertThat(DelegationGraphEngine.outgoingChain(A, chain)).containsExactly(B, C);
        assertThat(DelegationGraphEngine.outgoingChain(C, chain)).isEmpty();
    }

    /** Noa -> Omer -> Yael, and Dan -> Yael. */
    @Test
    void incomingPowerCountsDirectAndIndirectDelegators() {
        long noa = 1;
        long omer = 2;
        long yael = 3;
        long dan = 4;
        IncomingPower power = DelegationGraphEngine.incomingPower(yael, Map.of(noa, omer, omer, yael, dan, yael));
        assertThat(power.behindEachDirectDelegator()).isEqualTo(Map.of(omer, 1, dan, 0));
        assertThat(power.directCount()).isEqualTo(2);
        assertThat(power.totalDelegatedCount()).isEqualTo(3);
        assertThat(power.effectiveVotingPower()).isEqualTo(4);
        assertThat(power.cycleRiskUserIds()).containsExactlyInAnyOrder(noa, omer, dan);

        IncomingPower nobody = DelegationGraphEngine.incomingPower(noa, Map.of(noa, omer));
        assertThat(nobody.directCount() + nobody.totalDelegatedCount()).isZero();
        assertThat(nobody.effectiveVotingPower()).isEqualTo(1);
    }

    @Test
    @Timeout(5)
    void veryDeepChainsAndCorruptCyclesAreHandled() {
        int depth = 100_000;
        Map<Long, Long> chain = new HashMap<>();
        for (long id = 1; id < depth; id++) {
            chain.put(id, id + 1);
        }
        assertThat(DelegationGraphEngine.detectCycle(depth, 1, chain)).hasSize(depth + 1);
        IncomingPower power = DelegationGraphEngine.incomingPower(depth, chain);
        assertThat(power.totalDelegatedCount()).isEqualTo(depth - 1);
        assertThat(power.behindEachDirectDelegator()).isEqualTo(Map.of(depth - 1L, depth - 2));

        Map<Long, Long> corrupt = Map.of(A, B, B, C, C, B);
        assertThat(DelegationGraphEngine.detectCycle(D, A, corrupt)).isEmpty();
        assertThat(DelegationGraphEngine.outgoingChain(A, corrupt)).containsExactly(B, C);
        assertThat(DelegationGraphEngine.incomingPower(B, corrupt).totalDelegatedCount()).isEqualTo(2);
    }

    /** The warning before the click and the rule on the server must always agree. */
    /** After one change, everybody with an open page needs their own numbers. 20,000 members in pairs. */
    @Test
    void theGraphIsTurnedAroundOnceForAllViewers() {
        Map<Long, Long> pairs = new HashMap<>();
        for (long id = 1; id <= 20_000; id += 2) {
            pairs.put(id, id + 1);
        }
        List<Long> everybody = LongStream.rangeClosed(1, 20_000).boxed().toList();
        Map<Long, IncomingPower> powers = assertTimeoutPreemptively(Duration.ofSeconds(3),
                () -> DelegationGraphEngine.incomingPowers(everybody, pairs));
        assertThat(powers).hasSize(20_000);
        assertThat(powers.get(1L).effectiveVotingPower()).isEqualTo(1);
        assertThat(powers.get(2L)).isEqualTo(DelegationGraphEngine.incomingPower(2, pairs));
        assertThat(powers.get(20_000L).cycleRiskUserIds()).containsExactly(19_999L);
    }

    @Test
    void theRiskListIsExactlyTheChoicesThatWouldBeRejected() {
        Random random = new Random(7);
        for (int round = 0; round < 500; round++) {
            Map<Long, Long> graph = new HashMap<>();
            for (int i = 0; i < 20; i++) {
                long from = 1 + random.nextInt(10);
                long to = 1 + random.nextInt(10);
                if (DelegationGraphEngine.detectCycle(from, to, graph).isEmpty()) {
                    graph.put(from, to);
                }
            }
            for (long user = 1; user <= 10; user++) {
                assertThat(DelegationGraphEngine.outgoingChain(user, graph)).doesNotContain(user); // Still no cycle
                Set<Long> rejected = new HashSet<>();
                for (long other = 1; other <= 10; other++) {
                    List<Long> cycle = DelegationGraphEngine.detectCycle(user, other, graph);
                    if (other != user && !cycle.isEmpty()) {
                        rejected.add(other);
                    }
                }
                IncomingPower power = DelegationGraphEngine.incomingPower(user, graph);
                assertThat(power.cycleRiskUserIds()).isEqualTo(rejected);
                assertThat(power.totalDelegatedCount()).isEqualTo(power.directCount()
                        + power.behindEachDirectDelegator().values().stream().mapToInt(Integer::intValue).sum());
            }
        }
    }
}
