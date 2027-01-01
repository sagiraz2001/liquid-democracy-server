package com.college.services;

import com.college.exceptions.ApiException;
import com.college.models.ProposalResult;
import com.college.models.ProposalStatus;
import com.college.models.User;
import com.college.responses.TallyEvent;
import com.college.services.LiveStreams.Event;
import com.college.services.LiveStreams.Stream;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.event.ContextClosedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.time.Clock;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Collectors;

/**
 * Live results over Server-Sent Events. Every event holds the complete result and the viewer's own vote, so a
 * missed one does no harm. The result is counted once for all viewers of a proposal.
 * <p>
 * Results of one proposal are read one at a time, under the lock of its Topic, so an older result can never replace
 * a newer one. The database is used only for that short read, never while a stream is waiting.
 */
@Service
public class ProposalStreamService {

    private static final Logger LOGGER = LoggerFactory.getLogger(ProposalStreamService.class);
    private static final int READER_THREADS = 4;

    private final ConcurrentHashMap<Long, Topic> topicsByProposal = new ConcurrentHashMap<>();
    private final ThreadPoolExecutor readers = LiveStreams.threads("live-results-read", READER_THREADS);
    private final LiveStreams streams;
    private final ProposalService proposalService;
    private final Clock clock;

    public ProposalStreamService(ProposalService proposalService, Clock clock,
                                 @Value("${proposals.stream.max-per-user}") int maxPerUser,
                                 @Value("${proposals.stream.max-seconds}") long maxSeconds) {
        this.proposalService = proposalService;
        this.clock = clock;
        this.streams = new LiveStreams("live-results", maxPerUser, maxSeconds);
    }

    /** The first event is the current result. For a closed proposal it is also the last one. */
    public SseEmitter open(User viewer, String id) {
        long proposalId = ProposalService.parseId(id);
        Stream stream = streams.open(viewer.id());
        try {
            subscribe(stream, proposalId);
        } catch (RuntimeException e) {
            stream.release();
            throw e;
        }
        return stream.emitter();
    }

    /** Call after the change is committed. Several quick changes may be sent as one update with the latest result. */
    public void publish(long proposalId) {
        Topic topic = topicsByProposal.get(proposalId);
        if (topic != null) {
            requestRefresh(topic);
        }
    }

    /** A delegation belongs to no single proposal: it can change every result that is not final yet. */
    public void publishAll() {
        topicsByProposal.values().forEach(this::requestRefresh);
    }

    /** Checks only proposals that somebody is watching, and reaches the database only when one opens or closes. */
    @Scheduled(fixedDelayString = "${proposals.stream.status-check-ms}")
    public void announceStatusChanges() {
        for (Topic topic : topicsByProposal.values()) {
            ProposalResult last = topic.lastResult;
            if (last == null || last.status() != ProposalStatus.at(clock.instant(), last.proposal().opensAt(),
                    last.proposal().closesAt())) {
                requestRefresh(topic);
            }
        }
    }

    @Scheduled(fixedRateString = "${proposals.stream.heartbeat-ms}")
    public void sendHeartbeats() {
        streams.sendHeartbeats();
    }

    public int openStreams() {
        return streams.all().size();
    }

    @EventListener(ContextClosedEvent.class)
    public void closeAll() {
        streams.closeAll();
    }

    @PreDestroy
    void stopThreads() {
        readers.shutdownNow();
        streams.stopThreads();
    }

    private void subscribe(Stream stream, long proposalId) {
        boolean subscribed = false;
        while (!subscribed) {
            Topic topic = topicsByProposal.computeIfAbsent(proposalId, Topic::new);
            synchronized (topic) {
                if (topic.isRemoved) {
                    continue; // Its last viewer left just now
                }
                topic.viewers.add(stream);
                try {
                    ProposalResult last = topic.lastResult;
                    ProposalResult result = readResult(topic);
                    if (last != null && last.status() == result.status()) {
                        offer(result, stream);
                    } else { // The status check would no longer see a difference, so the others are told here
                        topic.viewers.forEach(viewer -> offer(result, viewer));
                    }
                    subscribed = true;
                } catch (RuntimeException e) {
                    leave(topic, stream);
                    throw e;
                }
            }
            stream.whenReleased(() -> leave(topic, stream));
        }
    }

    private void leave(Topic topic, Stream stream) {
        synchronized (topic) {
            topic.viewers.remove(stream);
            if (topic.viewers.isEmpty() && !topic.isRemoved) {
                topic.isRemoved = true;
                topicsByProposal.remove(topic.proposalId, topic);
            }
        }
    }

    private void requestRefresh(Topic topic) {
        if (topic.isRefreshRequested.compareAndSet(false, true)) {
            readers.execute(() -> refresh(topic));
        }
    }

    private void refresh(Topic topic) {
        synchronized (topic) {
            topic.isRefreshRequested.set(false); // Before reading, so that a later change asks for another refresh
            if (topic.isRemoved) {
                return;
            }
            try {
                ProposalResult result = readResult(topic);
                topic.viewers.forEach(viewer -> offer(result, viewer));
            } catch (ApiException e) { // Removed from the database, so there is nothing to watch any more
                topic.viewers.forEach(Stream::end);
            } catch (RuntimeException e) {
                topic.lastResult = null; // The next status check tries again
                LOGGER.warn("Could not refresh live results ({})", e.getClass().getSimpleName());
            }
        }
    }

    /** Only inside synchronized (topic). */
    private ProposalResult readResult(Topic topic) {
        Set<Long> viewerIds = topic.viewers.stream().map(Stream::userId).collect(Collectors.toSet());
        ProposalResult result = proposalService.result(topic.proposalId, viewerIds);
        topic.lastResult = result;
        return result;
    }

    private static void offer(ProposalResult result, Stream viewer) {
        viewer.offer(new Event("tally", TallyEvent.of(result, viewer.userId()), result.outcome().tally().isFinal()));
    }

    /** A proposal that is being watched. Its fields are changed only inside synchronized (topic). */
    private static final class Topic {
        private final long proposalId;
        private final Set<Stream> viewers = new HashSet<>();
        private final AtomicBoolean isRefreshRequested = new AtomicBoolean();
        private volatile ProposalResult lastResult;
        private boolean isRemoved;

        private Topic(long proposalId) {
            this.proposalId = proposalId;
        }
    }
}
