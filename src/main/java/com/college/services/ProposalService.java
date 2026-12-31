package com.college.services;

import com.college.exceptions.ApiException;
import com.college.models.MyVote;
import com.college.models.Proposal;
import com.college.models.ProposalBoard;
import com.college.models.ProposalCounts;
import com.college.models.ProposalResult;
import com.college.models.ProposalStatus;
import com.college.models.ProposalTopic;
import com.college.models.ProposalView;
import com.college.models.Tally;
import com.college.models.User;
import com.college.models.VoteChoice;
import com.college.repositories.ProposalRepository;
import com.college.repositories.VoteRepository;
import com.college.requests.CreateProposalRequest;
import com.college.utils.ErrorCodes;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/** Publishing and reading proposals. Nothing here changes a published proposal: that is a course requirement. */
@Service
public class ProposalService {

    private static final int MIN_TITLE_LENGTH = 5;
    private static final int MAX_TITLE_LENGTH = 120;
    private static final int MIN_DESCRIPTION_LENGTH = 10;
    private static final int MAX_DESCRIPTION_LENGTH = 2000;
    private static final Duration CLOCK_TOLERANCE = Duration.ofSeconds(60);
    private static final Duration MIN_DURATION = Duration.ofMinutes(1);
    private static final Duration MAX_DURATION = Duration.ofDays(365);
    /** Later years do not fit the four-digit ISO-8601 format, and very late ones do not fit the database. */
    private static final Instant LATEST_OPENING = Instant.parse("9998-01-01T00:00:00Z");
    /** Up to 18 digits always fit in a long. */
    private static final Pattern ID_PATTERN = Pattern.compile("[1-9][0-9]{0,17}");
    /** Spaces of all kinds, and letters and symbols that are drawn as nothing. */
    private static final Pattern BLANK_CHARACTERS =
            Pattern.compile("[\\p{Z}\\u115F\\u1160\\u3164\\uFFA0\\u2800]");
    private static final Pattern COMBINING_MARKS = Pattern.compile("\\p{M}");

    private final ProposalRepository proposalRepository;
    private final VoteRepository voteRepository;
    private final TallyService tallyService;
    private final IpRateLimiter rateLimiter;
    private final TransactionTemplate transactionTemplate;
    private final TransactionTemplate oneSnapshot;
    private final Clock clock;

    public ProposalService(ProposalRepository proposalRepository, VoteRepository voteRepository,
                           TallyService tallyService, IpRateLimiter rateLimiter,
                           PlatformTransactionManager transactionManager, Clock clock) {
        this.proposalRepository = proposalRepository;
        this.voteRepository = voteRepository;
        this.tallyService = tallyService;
        this.rateLimiter = rateLimiter;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
        this.oneSnapshot = new TransactionTemplate(transactionManager);
        this.oneSnapshot.setReadOnly(true);
        this.oneSnapshot.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        this.clock = clock;
    }

    /**
     * The proposals and their counts are read from one snapshot of the database, so they always match. Results
     * are added after that transaction, because freezing a newly closed proposal has to write.
     */
    public ProposalBoard list(String status, String topic, User viewer) {
        ProposalStatus statusFilter = status == null ? null : parse(ProposalStatus.class, status, "הסטטוס חסר או אינו מוכר.");
        ProposalTopic topicFilter = topic == null ? null : parseTopic(topic);
        Instant now = now();
        List<Proposal> proposals = new ArrayList<>();
        ProposalCounts counts = oneSnapshot.execute(transaction -> {
            proposals.addAll(proposalRepository.findAll(statusFilter, topicFilter, now));
            return proposalRepository.count(now);
        });
        return new ProposalBoard(views(proposals, viewer, now), counts, now);
    }

    public ProposalView get(String id, User viewer) {
        return view(find(parseId(id)), viewer);
    }

    /** The current state of a proposal that was already read. Its own fields never change. */
    ProposalView view(Proposal proposal, User viewer) {
        return views(List.of(proposal), viewer, now()).get(0);
    }

    /** The part of a proposal that everybody may see live. */
    ProposalResult result(long id) {
        Proposal proposal = find(id);
        Instant now = now();
        return new ProposalResult(proposal, tallyService.tallies(List.of(proposal), now).get(id), now);
    }

    private List<ProposalView> views(List<Proposal> proposals, User viewer, Instant now) {
        Map<Long, Tally> tallies = tallyService.tallies(proposals, now);
        Map<Long, VoteChoice> ownChoices =
                voteRepository.findChoices(viewer.id(), proposals.stream().map(Proposal::id).toList());
        return proposals.stream().map(proposal -> new ProposalView(proposal, tallies.get(proposal.id()),
                MyVote.of(ownChoices.get(proposal.id())), now)).toList();
    }

    private Proposal find(long id) {
        return proposalRepository.findById(id)
                .orElseThrow(() -> new ApiException(ErrorCodes.ERROR_CODE_NOT_FOUND));
    }

    /** The creator is the authenticated user; the request has no field that could name another one. */
    public ProposalView publish(User creator, CreateProposalRequest request, String clientIp) {
        String title = TextCleaner.singleLine(withoutBlankCharacters(request.title()),
                "הכותרת מכילה תווים שאינם מותרים, או יותר משורה אחת.");
        requireLength(title, MIN_TITLE_LENGTH, MAX_TITLE_LENGTH, "הכותרת חייבת להכיל 5 עד 120 תווים.");
        String description = TextCleaner.multiLine(withoutBlankCharacters(request.description()),
                "התיאור מכיל תווים שאינם מותרים.");
        requireLength(description, MIN_DESCRIPTION_LENGTH, MAX_DESCRIPTION_LENGTH,
                "התיאור חייב להכיל 10 עד 2,000 תווים.");
        ProposalTopic topic = parseTopic(request.topic());

        Instant now = now();
        Instant opensAt = Boolean.TRUE.equals(request.openNow()) ? now : openingTime(request.opensAt(), now);
        Instant closesAt = parseTime(request.closesAt(), "מועד הסגירה חסר או אינו תקין.");
        if (closesAt.isBefore(opensAt.plus(MIN_DURATION))) {
            throw invalid("מועד הסגירה חייב להיות לפחות דקה אחרי מועד הפתיחה.");
        }
        if (closesAt.isAfter(opensAt.plus(MAX_DURATION))) {
            throw invalid("הצעה יכולה להיות פתוחה עד 365 ימים.");
        }
        if (!rateLimiter.allowProposal(creator.id(), clientIp)) {
            throw new ApiException(ErrorCodes.ERROR_CODE_TOO_MANY_ATTEMPTS);
        }
        // One transaction: if the answer cannot be read, nothing was published, and trying again is safe.
        return transactionTemplate.execute(transaction -> views(List.of(proposalRepository.create(title, description,
                topic, creator.id(), opensAt, closesAt, now)), creator, now).get(0));
    }

    /** A time slightly in the past is a clock difference: it means now, so nothing opens before it is published. */
    private static Instant openingTime(String value, Instant now) {
        Instant opensAt = parseTime(value, "מועד הפתיחה חסר או אינו תקין.");
        if (opensAt.isBefore(now.minus(CLOCK_TOLERANCE))) {
            throw invalid("מועד הפתיחה כבר עבר.");
        }
        if (opensAt.isAfter(LATEST_OPENING)) {
            throw invalid("מועד הפתיחה חסר או אינו תקין.");
        }
        return opensAt.isBefore(now) ? now : opensAt;
    }

    /** ISO-8601 with an offset or Z. Without one, the moment would depend on the reader's time zone. */
    private static Instant parseTime(String value, String error) {
        try {
            return OffsetDateTime.parse(value == null ? "" : value).toInstant().truncatedTo(ChronoUnit.MILLIS);
        } catch (DateTimeException e) {
            throw invalid(error);
        }
    }

    /** Whole milliseconds, like JavaScript. PostgreSQL would round nanoseconds, possibly into the future. */
    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MILLIS);
    }

    private static String withoutBlankCharacters(String value) {
        return value == null ? "" : BLANK_CHARACTERS.matcher(value).replaceAll(" ");
    }

    /** Marks are drawn on the previous letter, so they do not help a text reach its minimum length. */
    private static void requireLength(String text, int min, int max, String error) {
        if (text.length() > max || COMBINING_MARKS.matcher(text).replaceAll("").length() < min) {
            throw invalid(error);
        }
    }

    static long parseId(String id) {
        if (!ID_PATTERN.matcher(id).matches()) {
            throw invalid("מזהה ההצעה אינו תקין.");
        }
        return Long.parseLong(id);
    }

    private static ProposalTopic parseTopic(String value) {
        return parse(ProposalTopic.class, value, "הנושא חסר או אינו מוכר.");
    }

    /** Only the exact name of a constant is accepted. */
    static <E extends Enum<E>> E parse(Class<E> type, String value, String error) {
        for (E constant : type.getEnumConstants()) {
            if (constant.name().equals(value)) {
                return constant;
            }
        }
        throw invalid(error);
    }

    private static ApiException invalid(String message) {
        return new ApiException(ErrorCodes.ERROR_CODE_VALIDATION_FAILED, message);
    }
}
