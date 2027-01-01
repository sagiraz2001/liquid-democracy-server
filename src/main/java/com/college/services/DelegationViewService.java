package com.college.services;

import com.college.engine.DelegationGraphEngine;
import com.college.engine.DelegationGraphEngine.IncomingPower;
import com.college.exceptions.ApiException;
import com.college.models.Community;
import com.college.models.Member;
import com.college.models.User;
import com.college.repositories.DelegationRepository;
import com.college.responses.CandidateDto;
import com.college.responses.CandidateListResponse;
import com.college.responses.ContactDto;
import com.college.responses.DelegationState;
import com.college.responses.DelegationState.DirectDelegator;
import com.college.responses.DelegationState.Incoming;
import com.college.utils.ErrorCodes;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * What a member may see about delegations: their own delegate and chain, who delegates to them, and whom they could
 * choose. Every method takes the logged-in user, so nobody can ask about somebody else.
 */
@Service
public class DelegationViewService {

    private static final int MAX_SEARCH_LENGTH = 255;
    private static final Comparator<Member> BY_NAME =
            Comparator.comparing(Member::fullName, String.CASE_INSENSITIVE_ORDER).thenComparing(Member::email);

    private final DelegationRepository delegationRepository;
    private final Clock clock;

    public DelegationViewService(DelegationRepository delegationRepository, Clock clock) {
        this.delegationRepository = delegationRepository;
        this.clock = clock;
    }

    public DelegationState state(User user) {
        requireCommunityMember(user);
        DelegationState state = states(List.of(user.id())).get(user.id());
        if (state == null) { // Moved to another scope since the session was checked
            throw new ApiException(ErrorCodes.ERROR_CODE_NOT_FOUND);
        }
        return state;
    }

    /** The own state of each of these users, from one read of the community. */
    Map<Long, DelegationState> states(Collection<Long> userIds) {
        Community community = delegationRepository.loadCommunity();
        Instant now = clock.instant().truncatedTo(ChronoUnit.MILLIS);
        Map<Long, IncomingPower> powers = DelegationGraphEngine.incomingPowers(userIds, community.delegations());
        Map<Long, DelegationState> states = new HashMap<>();
        for (Long userId : userIds) {
            if (community.members().containsKey(userId)) {
                states.put(userId, state(userId, community, powers.get(userId), now));
            }
        }
        return states;
    }

    private static DelegationState state(long userId, Community community, IncomingPower power, Instant now) {
        List<ContactDto> chain = DelegationGraphEngine.outgoingChain(userId, community.delegations()).stream()
                .map(id -> ContactDto.from(community.members().get(id))).toList();
        List<DirectDelegator> delegators = power.behindEachDirectDelegator().keySet().stream()
                .map(community.members()::get).sorted(BY_NAME)
                .map(member -> DirectDelegator.from(member, power.behindEachDirectDelegator().get(member.id()))).toList();
        return new DelegationState(chain.isEmpty() ? null : chain.get(0), chain, new Incoming(power.directCount(),
                power.totalDelegatedCount(), power.effectiveVotingPower(), delegators), now);
    }

    /**
     * Everybody else in the community. The search runs in Java: the whole community is needed for the cycle warning
     * anyway, and the text never becomes part of a query. An empty filter means "all".
     */
    public CandidateListResponse candidates(User user, String search, String department) {
        requireCommunityMember(user);
        String text = filter(search).toLowerCase(Locale.ROOT);
        String wantedDepartment = filter(department);
        Community community = delegationRepository.loadCommunity();
        Instant now = clock.instant().truncatedTo(ChronoUnit.MILLIS);
        Long delegate = community.delegations().get(user.id());
        IncomingPower power = DelegationGraphEngine.incomingPower(user.id(), community.delegations());
        List<Member> others = community.members().values().stream().filter(member -> member.id() != user.id()).toList();
        List<CandidateDto> candidates = others.stream()
                .filter(member -> wantedDepartment.isEmpty() || wantedDepartment.equals(member.department()))
                .filter(member -> contains(member.fullName(), text) || contains(member.department(), text)
                        || contains(member.email(), text))
                .sorted(BY_NAME)
                .map(member -> CandidateDto.from(member, Objects.equals(delegate, member.id()),
                        power.cycleRiskUserIds().contains(member.id())))
                .toList();
        List<String> departments = others.stream().map(Member::department).filter(Objects::nonNull).distinct().sorted().toList();
        return new CandidateListResponse(candidates, departments, now);
    }

    /** For everybody else, community delegations do not exist. */
    static void requireCommunityMember(User user) {
        if (!user.isInCommunity()) {
            throw new ApiException(ErrorCodes.ERROR_CODE_NOT_FOUND);
        }
    }

    private static String filter(String value) {
        String text = value == null ? "" : value.strip();
        if (text.length() > MAX_SEARCH_LENGTH) {
            throw new ApiException(ErrorCodes.ERROR_CODE_VALIDATION_FAILED, "טקסט החיפוש ארוך מדי.");
        }
        return text;
    }

    private static boolean contains(String value, String lowerCaseText) {
        return value != null && value.toLowerCase(Locale.ROOT).contains(lowerCaseText);
    }
}
