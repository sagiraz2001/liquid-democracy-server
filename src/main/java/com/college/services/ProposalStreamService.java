package com.college.services;

import com.college.exceptions.ApiException;
import com.college.models.ProposalResult;
import com.college.models.ProposalStatus;
import com.college.models.User;
import com.college.responses.TallyEvent;
import com.college.utils.ErrorCodes;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.event.ContextClosedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.http.MediaType;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Live results over Server-Sent Events. Every event holds the complete result, so a missed one does no harm.
 * <ul>
 * <li>Results of one proposal are read one at a time, under the lock of its Topic, so an older result can never
 * replace a newer one. The database is used only for that short read, never while a stream is waiting.</li>
 * <li>Sending has its own threads, apart from the reading. A viewer with a slow connection blocks one of them
 * until the connection times out, and delays neither voters nor other viewers.</li>
 * </ul>
 */
@Service
public class ProposalStreamService {

    private static final Logger LOGGER = LoggerFactory.getLogger(ProposalStreamService.class);
    private static final int READER_THREADS = 4;
    private static final int SENDER_THREADS = 64;
    private static final long PROBE_MILLIS = 60;
    private static final TallyEvent HEARTBEAT = new TallyEvent(0, null, null, null);

    private final ConcurrentHashMap<Long, Topic> topicsByProposal = new ConcurrentHashMap<>();
    /** Used only inside synchronized (streamsByUser). */
    private final Map<Long, Set<Stream>> streamsByUser = new HashMap<>();
    private final ThreadPoolExecutor readers = threads("live-results-read", READER_THREADS);
    private final ThreadPoolExecutor senders = threads("live-results-send", SENDER_THREADS);
    private final ProposalService proposalService;
    private final Clock clock;
    private final int maxPerUser;
    private final long maxMillis;

    public ProposalStreamService(ProposalService proposalService, Clock clock,
                                 @Value("${proposals.stream.max-per-user}") int maxPerUser,
                                 @Value("${proposals.stream.max-seconds}") long maxSeconds) {
        this.proposalService = proposalService;
        this.clock = clock;
        this.maxPerUser = maxPerUser;
        this.maxMillis = Duration.ofSeconds(maxSeconds).toMillis();
    }

    /** The first event is the current result. For a closed proposal it is also the last one. */
    public SseEmitter open(User viewer, String id) {
        long proposalId = ProposalService.parseId(id);
        Stream stream = new Stream(viewer.id());
        if (!register(stream)) {
            findClosedConnections(viewer.id());
            if (!register(stream)) {
                throw new ApiException(ErrorCodes.ERROR_CODE_TOO_MANY_STREAMS,
                        "יותר מדי חלונות פתוחים. סגרו חלון ונסו שוב.");
            }
        }
        try {
            subscribe(stream, proposalId);
        } catch (RuntimeException e) {
            release(stream);
            throw e;
        }
        return stream.emitter;
    }

    /** Call after the change is committed. Several quick changes may be sent as one update with the latest result. */
    public void publish(long proposalId) {
        Topic topic = topicsByProposal.get(proposalId);
        if (topic != null) {
            requestRefresh(topic);
        }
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

    /** Keeps proxies from closing a quiet connection, and is how the server notices that a viewer has left. */
    @Scheduled(fixedRateString = "${proposals.stream.heartbeat-ms}")
    public void sendHeartbeats() {
        allStreams().forEach(Stream::offerHeartbeat);
    }

    public int openStreams() {
        return allStreams().size();
    }

    /** Before the web server stops: otherwise a graceful shutdown would wait for streams that never end. */
    @EventListener(ContextClosedEvent.class)
    public void closeAll() {
        allStreams().forEach(stream -> {
            release(stream);
            stream.emitter.complete();
        });
    }

    @PreDestroy
    void stopThreads() {
        readers.shutdownNow();
        senders.shutdownNow();
    }

    /** Threads are created when they are needed, and end after 30 quiet seconds. */
    private static ThreadPoolExecutor threads(String name, int max) {
        ThreadPoolExecutor executor = new ThreadPoolExecutor(max, max, 30, TimeUnit.SECONDS,
                new LinkedBlockingQueue<>(), task -> {
                    Thread thread = new Thread(task, name);
                    thread.setDaemon(true);
                    return thread;
                }, new ThreadPoolExecutor.DiscardPolicy()); // Discards only after the shutdown
        executor.allowCoreThreadTimeOut(true);
        return executor;
    }

    private void subscribe(Stream stream, long proposalId) {
        boolean subscribed = false;
        while (!subscribed) {
            Topic topic = topicsByProposal.computeIfAbsent(proposalId, Topic::new);
            synchronized (topic) {
                if (topic.isRemoved) {
                    continue; // Its last viewer left just now
                }
                try {
                    ProposalResult last = topic.lastResult;
                    ProposalResult result = proposalService.result(proposalId);
                    topic.lastResult = result;
                    topic.streams.add(stream);
                    stream.topic = topic;
                    TallyEvent event = TallyEvent.from(result);
                    if (last != null && last.status() == result.status()) {
                        stream.offer(event);
                    } else { // The status check would no longer see a difference, so the others are told here
                        topic.streams.forEach(viewer -> viewer.offer(event));
                    }
                    subscribed = true;
                } finally {
                    removeIfUnused(topic);
                }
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
                ProposalResult result = proposalService.result(topic.proposalId);
                topic.lastResult = result;
                TallyEvent event = TallyEvent.from(result);
                topic.streams.forEach(stream -> stream.offer(event));
            } catch (RuntimeException e) {
                topic.lastResult = null; // The next status check tries again
                LOGGER.warn("Could not refresh live results ({})", e.getClass().getSimpleName());
            }
        }
    }

    private boolean register(Stream stream) {
        synchronized (streamsByUser) {
            Set<Stream> own = streamsByUser.computeIfAbsent(stream.userId, id -> new HashSet<>());
            return own.size() < maxPerUser && own.add(stream);
        }
    }

    /** Can be called several times for the same stream, and from any thread. */
    private void release(Stream stream) {
        synchronized (streamsByUser) {
            Set<Stream> own = streamsByUser.get(stream.userId);
            if (own != null && own.remove(stream) && own.isEmpty()) {
                streamsByUser.remove(stream.userId);
            }
        }
        Topic topic = stream.topic;
        if (topic != null) {
            synchronized (topic) {
                topic.streams.remove(stream);
                removeIfUnused(topic);
            }
        }
    }

    private void removeIfUnused(Topic topic) {
        if (topic.streams.isEmpty() && !topic.isRemoved) {
            topic.isRemoved = true;
            topicsByProposal.remove(topic.proposalId, topic);
        }
    }

    /**
     * A member who moves between pages leaves connections that look open until something is written to them.
     * The first write makes the other side answer that it is closed, and the second one fails.
     */
    private void findClosedConnections(long userId) {
        try {
            for (int i = 0; i < 2; i++) {
                List<Stream> own;
                synchronized (streamsByUser) {
                    own = List.copyOf(streamsByUser.getOrDefault(userId, Set.of()));
                }
                own.forEach(Stream::offerHeartbeat);
                Thread.sleep(PROBE_MILLIS);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private List<Stream> allStreams() {
        synchronized (streamsByUser) {
            List<Stream> all = new ArrayList<>();
            streamsByUser.values().forEach(all::addAll);
            return all;
        }
    }

    /** A proposal that is being watched. Its fields are changed only inside synchronized (topic). */
    private static final class Topic {
        private final long proposalId;
        private final Set<Stream> streams = new HashSet<>();
        private final AtomicBoolean isRefreshRequested = new AtomicBoolean();
        private volatile ProposalResult lastResult;
        private boolean isRemoved;

        private Topic(long proposalId) {
            this.proposalId = proposalId;
        }
    }

    /** One open connection. It holds at most one waiting event, because a newer result replaces an older one. */
    private final class Stream {
        private final long userId;
        private final SseEmitter emitter = new SseEmitter(maxMillis);
        private final AtomicReference<TallyEvent> waiting = new AtomicReference<>();
        private final AtomicBoolean isSending = new AtomicBoolean();
        private volatile Topic topic;

        private Stream(long userId) {
            this.userId = userId;
            emitter.onCompletion(() -> release(this));
            emitter.onError(error -> release(this));
            emitter.onTimeout(() -> {
                release(this);
                emitter.complete();
            });
        }

        private void offer(TallyEvent event) {
            waiting.set(event);
            startSending();
        }

        private void offerHeartbeat() {
            if (waiting.compareAndSet(null, HEARTBEAT)) {
                startSending();
            }
        }

        private void startSending() {
            if (isSending.compareAndSet(false, true)) {
                senders.execute(this::sendWaiting);
            }
        }

        private void sendWaiting() {
            for (TallyEvent event = waiting.getAndSet(null); event != null; event = waiting.getAndSet(null)) {
                send(event);
            }
            isSending.set(false);
            if (waiting.get() != null) { // Arrived between the last two lines
                startSending();
            }
        }

        private void send(TallyEvent event) {
            try {
                if (event == HEARTBEAT) {
                    emitter.send(SseEmitter.event().comment("keep-alive"));
                    return;
                }
                emitter.send(SseEmitter.event().name("tally").data(event, MediaType.APPLICATION_JSON));
                if (event.tally().isFinal()) {
                    release(this);
                    emitter.complete();
                }
            } catch (IOException | IllegalStateException e) {
                release(this); // The viewer has left; the container ends the request itself
            }
        }
    }
}
