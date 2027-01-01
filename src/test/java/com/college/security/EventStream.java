package com.college.security;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/** A minimal EventSource: reads Server-Sent Events in the background. */
final class EventStream implements AutoCloseable {

    private static final String END = "end of stream";

    final HttpResponse<InputStream> response;
    final AtomicInteger comments = new AtomicInteger();
    private final BlockingQueue<String> events = new LinkedBlockingQueue<>();
    private final ObjectMapper json = new ObjectMapper();

    EventStream(HttpClient http, HttpRequest request) throws Exception {
        response = http.send(request, HttpResponse.BodyHandlers.ofInputStream());
        Thread reader = new Thread(this::read, "event-stream");
        reader.setDaemon(true);
        reader.start();
    }

    private void read() {
        try (var lines = new BufferedReader(new InputStreamReader(response.body(), StandardCharsets.UTF_8))) {
            String event = "";
            for (String line = lines.readLine(); line != null; line = lines.readLine()) {
                if (line.startsWith(":")) {
                    comments.incrementAndGet();
                } else if (!line.isEmpty()) {
                    event += line + "\n";
                } else if (!event.isEmpty()) {
                    events.add(event);
                    event = "";
                }
            }
        } catch (IOException e) {
            // Closed by this side
        }
        events.add(END);
    }

    /** The next event must be a tally with exactly the documented fields. */
    JsonNode nextTally() throws Exception {
        return next("tally", "proposalId", "status", "tally", "myVote", "serverTime");
    }

    JsonNode nextDelegation() throws Exception {
        return next("delegation", "delegate", "outgoingChain", "incoming", "serverTime");
    }

    private JsonNode next(String name, String... fields) throws Exception {
        String event = events.poll(8, TimeUnit.SECONDS);
        assertThat(event).isNotNull().startsWith("event:" + name + "\ndata:{");
        JsonNode data = json.readTree(event.substring(event.indexOf('{')));
        assertThat(data.fieldNames()).toIterable().containsExactly(fields);
        return data;
    }

    /** The last event before the stream goes quiet. */
    JsonNode lastTally() throws Exception {
        JsonNode last;
        do {
            last = nextTally();
            VoteTestBase.assertInvariant(last.get("tally"));
            Thread.sleep(400);
        } while (!events.isEmpty());
        return last;
    }

    void assertEnded() throws Exception {
        assertThat(events.poll(8, TimeUnit.SECONDS)).isEqualTo(END);
    }

    void assertQuiet() throws Exception {
        assertThat(events.poll(400, TimeUnit.MILLISECONDS)).isNull();
    }

    @Override
    public void close() throws IOException {
        response.body().close();
    }
}
