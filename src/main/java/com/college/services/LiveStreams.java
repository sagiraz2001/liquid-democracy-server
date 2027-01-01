package com.college.services;

import com.college.exceptions.ApiException;
import com.college.utils.ErrorCodes;
import org.springframework.http.MediaType;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * The open Server-Sent Events connections of one live page: the limit per user, heartbeats and sending. It knows
 * nothing about the database; the services that use it read what they need first and then offer it here.
 * <p>
 * Sending has its own threads, apart from the reading. A viewer with a slow connection blocks one of them until the
 * connection times out, and delays nobody else.
 */
final class LiveStreams {

    private static final int SENDER_THREADS = 64;
    private static final long PROBE_MILLIS = 60;
    private static final Event HEARTBEAT = new Event(null, null, false);
    private static final Event END = new Event(null, null, true);

    /** Used only inside synchronized (streamsByUser). */
    private final Map<Long, Set<Stream>> streamsByUser = new HashMap<>();
    private final ThreadPoolExecutor senders;
    private final int maxPerUser;
    private final long maxMillis;

    LiveStreams(String name, int maxPerUser, long maxSeconds) {
        this.senders = threads(name + "-send", SENDER_THREADS);
        this.maxPerUser = maxPerUser;
        this.maxMillis = Duration.ofSeconds(maxSeconds).toMillis();
    }

    /** The caller must release the stream if anything fails before its emitter is returned to the web server. */
    Stream open(long userId) {
        Stream stream = new Stream(userId);
        if (!register(stream)) {
            findClosedConnections(userId);
            if (!register(stream)) {
                throw new ApiException(ErrorCodes.ERROR_CODE_TOO_MANY_STREAMS,
                        "יותר מדי חלונות פתוחים. סגרו חלון ונסו שוב.");
            }
        }
        return stream;
    }

    /** Keeps proxies from closing a quiet connection, and is how the server notices that a viewer has left. */
    void sendHeartbeats() {
        all().forEach(Stream::offerHeartbeat);
    }

    List<Stream> all() {
        synchronized (streamsByUser) {
            List<Stream> all = new ArrayList<>();
            streamsByUser.values().forEach(all::addAll);
            return all;
        }
    }

    /** Before the web server stops: otherwise a graceful shutdown would wait for streams that never end. */
    void closeAll() {
        all().forEach(stream -> {
            stream.release();
            stream.emitter.complete();
        });
    }

    void stopThreads() {
        senders.shutdownNow();
    }

    /** Threads are created when they are needed, and end after 30 quiet seconds. */
    static ThreadPoolExecutor threads(String name, int max) {
        ThreadPoolExecutor executor = new ThreadPoolExecutor(max, max, 30, TimeUnit.SECONDS,
                new LinkedBlockingQueue<>(), task -> {
                    Thread thread = new Thread(task, name);
                    thread.setDaemon(true);
                    return thread;
                }, new ThreadPoolExecutor.DiscardPolicy()); // Discards only after the shutdown
        executor.allowCoreThreadTimeOut(true);
        return executor;
    }

    private boolean register(Stream stream) {
        synchronized (streamsByUser) {
            Set<Stream> own = streamsByUser.computeIfAbsent(stream.userId, id -> new HashSet<>());
            return own.size() < maxPerUser && own.add(stream);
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

    /** isLast ends the stream after the event. */
    record Event(String name, Object data, boolean isLast) {
    }

    /** One open connection. It holds at most one waiting event, because newer data replaces older data. */
    final class Stream {
        private final long userId;
        private final SseEmitter emitter = new SseEmitter(maxMillis);
        private final AtomicReference<Event> waiting = new AtomicReference<>();
        private final AtomicBoolean isSending = new AtomicBoolean();
        /** These two are used only inside synchronized (this). */
        private boolean isReleased;
        private Runnable onRelease = () -> { };

        private Stream(long userId) {
            this.userId = userId;
            emitter.onCompletion(this::release);
            emitter.onError(error -> release());
            emitter.onTimeout(() -> {
                release();
                emitter.complete();
            });
        }

        long userId() {
            return userId;
        }

        SseEmitter emitter() {
            return emitter;
        }

        /** Runs the action when the connection ends, or now if it has already ended. */
        void whenReleased(Runnable action) {
            synchronized (this) {
                if (!isReleased) {
                    onRelease = action;
                    return;
                }
            }
            action.run();
        }

        /** Can be called several times, and from any thread. */
        void release() {
            synchronized (streamsByUser) {
                Set<Stream> own = streamsByUser.get(userId);
                if (own != null && own.remove(this) && own.isEmpty()) {
                    streamsByUser.remove(userId);
                }
            }
            Runnable action;
            synchronized (this) {
                isReleased = true;
                action = onRelease;
                onRelease = () -> { };
            }
            action.run();
        }

        void offer(Event event) {
            waiting.set(event);
            startSending();
        }

        /** Ends the stream without an event. */
        void end() {
            offer(END);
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
            for (Event event = waiting.getAndSet(null); event != null; event = waiting.getAndSet(null)) {
                send(event);
            }
            isSending.set(false);
            if (waiting.get() != null) { // Arrived between the last two lines
                startSending();
            }
        }

        private void send(Event event) {
            try {
                if (event == HEARTBEAT) {
                    emitter.send(SseEmitter.event().comment("keep-alive"));
                    return;
                }
                if (event != END) {
                    emitter.send(SseEmitter.event().name(event.name()).data(event.data(), MediaType.APPLICATION_JSON));
                }
                if (event.isLast()) {
                    release();
                    emitter.complete();
                }
            } catch (IOException | IllegalStateException e) {
                release(); // The viewer has left; the container ends the request itself
            }
        }
    }
}
