package com.college.services;

import com.college.models.User;
import com.college.responses.DelegationState;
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

import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Collectors;

/**
 * Live delegations over Server-Sent Events. Every event is the viewer's own complete state, like GET /delegations/me.
 * After any change in the community everybody gets a fresh one: a change far away can alter a member's chain, power
 * and the candidates who would close a cycle. The states are made from one read of the community, and the database
 * is not used while a stream is waiting.
 */
@Service
public class DelegationStreamService {

    private static final Logger LOGGER = LoggerFactory.getLogger(DelegationStreamService.class);

    /** States are read and offered one at a time, so an older one can never replace a newer one. */
    private final Object readLock = new Object();
    private final AtomicBoolean isRefreshRequested = new AtomicBoolean();
    private volatile boolean isStale;
    private final ThreadPoolExecutor reader = LiveStreams.threads("live-delegations-read", 1);
    private final LiveStreams streams;
    private final DelegationViewService viewService;

    public DelegationStreamService(DelegationViewService viewService,
                                   @Value("${delegations.stream.max-per-user}") int maxPerUser,
                                   @Value("${delegations.stream.max-seconds}") long maxSeconds) {
        this.viewService = viewService;
        this.streams = new LiveStreams("live-delegations", maxPerUser, maxSeconds);
    }

    /** The first event is the current state. */
    public SseEmitter open(User viewer) {
        DelegationViewService.requireCommunityMember(viewer);
        Stream stream = streams.open(viewer.id());
        try {
            synchronized (readLock) {
                offer(stream, viewService.state(viewer));
            }
        } catch (RuntimeException e) {
            stream.release();
            throw e;
        }
        return stream.emitter();
    }

    /** Call after the change is committed. Several quick changes may be sent as one update. */
    public void publish() {
        if (isRefreshRequested.compareAndSet(false, true)) {
            reader.execute(this::refresh);
        }
    }

    @Scheduled(fixedDelayString = "${proposals.stream.status-check-ms}")
    public void retryFailedRefresh() {
        if (isStale) {
            publish();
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
        reader.shutdownNow();
        streams.stopThreads();
    }

    private void refresh() {
        synchronized (readLock) {
            isRefreshRequested.set(false); // Before reading, so that a later change asks for another refresh
            List<Stream> viewers = streams.all();
            if (viewers.isEmpty()) {
                isStale = false;
                return;
            }
            try {
                Map<Long, DelegationState> states =
                        viewService.states(viewers.stream().map(Stream::userId).collect(Collectors.toSet()));
                for (Stream viewer : viewers) {
                    DelegationState state = states.get(viewer.userId());
                    if (state != null) {
                        offer(viewer, state);
                    }
                }
                isStale = false;
            } catch (RuntimeException e) {
                isStale = true;
                LOGGER.warn("Could not refresh live delegations ({})", e.getClass().getSimpleName());
            }
        }
    }

    private static void offer(Stream viewer, DelegationState state) {
        viewer.offer(new Event("delegation", state, false));
    }
}
