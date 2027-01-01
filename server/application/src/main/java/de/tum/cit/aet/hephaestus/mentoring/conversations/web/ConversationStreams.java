package de.tum.cit.aet.hephaestus.mentoring.conversations.web;

import de.tum.cit.aet.hephaestus.mentoring.conversations.ConversationDTO;
import de.tum.cit.aet.hephaestus.mentoring.conversations.ConversationReadDTO;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.SmartLifecycle;
import org.springframework.core.task.AsyncTaskExecutor;
import org.springframework.http.HttpStatus;
import org.springframework.security.concurrent.DelegatingSecurityContextRunnable;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * The live streams of the conversations. Each stream asks the session for what changed after its last position, so a
 * reconnect misses nothing and no server has to be the one that the session knows. Each question checks the member's
 * access again.
 */
@Component
@ConditionalOnServerRole
@ConditionalOnProperty("hephaestus.runtime.url")
class ConversationStreams implements SmartLifecycle {
    /** The open pages of one person in one workspace. A page that lost its connection leaves at its next write. */
    static final int MAX_PER_PERSON = 10;

    /** Reads without a change before the stream says that it is still open. A proxy may close a quiet one after 60 s. */
    static final int QUIET_READS = 20;

    private static final Duration INSTALL = Duration.ofSeconds(5);

    private record Reader(long workspaceId, long accountId) {}

    private final ConversationTimeline timeline;
    private final ObjectMapper json;
    /** Each open stream holds one virtual thread. */
    private final AsyncTaskExecutor executor;
    /** Between two reads. */
    Duration pause = Duration.ofSeconds(1);

    private final ConcurrentHashMap<Reader, Set<ConversationEventEmitter>> open = new ConcurrentHashMap<>();
    private volatile boolean running;

    ConversationStreams(
            ConversationTimeline timeline,
            ObjectMapper json,
            @Qualifier("monitoringExecutor") AsyncTaskExecutor executor) {
        this.timeline = timeline;
        this.json = json;
        this.executor = executor;
    }

    /** @param first the snapshot that proved the reader's access */
    SseEmitter open(
            long workspace, long account, String conversation, JsonNode first, ConversationEventEmitter emitter) {
        var reader = new Reader(workspace, account);
        open.compute(reader, (key, own) -> {
            if (!running) throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE);
            var streams = own == null ? ConcurrentHashMap.<ConversationEventEmitter>newKeySet() : own;
            if (streams.size() >= MAX_PER_PERSON)
                throw new ResponseStatusException(
                        HttpStatus.TOO_MANY_REQUESTS, "Too many open pages show this conversation. Close one of them.");
            streams.add(emitter);
            return streams;
        });
        emitter.onCompletion(() -> close(reader, emitter));
        emitter.onTimeout(emitter::complete);
        executor.execute(new DelegatingSecurityContextRunnable(() -> follow(reader, conversation, first, emitter)));
        return emitter;
    }

    private void close(Reader reader, ConversationEventEmitter emitter) {
        open.computeIfPresent(reader, (key, own) -> {
            own.remove(emitter);
            return own.isEmpty() ? null : own;
        });
    }

    private boolean follows(Reader reader, ConversationEventEmitter emitter) {
        return running && open.getOrDefault(reader, Set.of()).contains(emitter);
    }

    private void follow(Reader reader, String conversation, JsonNode first, ConversationEventEmitter emitter) {
        try {
            if (!emitter.awaitInstalled(INSTALL)) return;
            long position = first.required("position").longValue();
            show(emitter, timeline.conversation(first));
            int quiet = 0;
            while (follows(reader, emitter)) {
                Thread.sleep(pause);
                var changes = timeline.changes(reader.workspaceId(), reader.accountId(), conversation, position);
                long next = changes.required("position").longValue();
                if (next == position) {
                    if (++quiet % QUIET_READS == 0)
                        emitter.send(SseEmitter.event().comment("ping").build());
                    continue;
                }
                quiet = 0;
                show(emitter, timeline.conversation(changes.required("snapshot")));
                for (var turn : changes.required("turns")) send(emitter, "turn", timeline.turn(turn));
                var entries = List.copyOf(changes.required("entries").values());
                for (var entry : timeline.entries(reader.workspaceId(), entries)) send(emitter, "entry", entry);
                position = next;
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } catch (IOException | RuntimeException failure) {
            // The client opens the stream again and starts from a new snapshot.
            emitter.completeWithError(failure);
        } finally {
            close(reader, emitter);
            emitter.complete();
        }
    }

    private void show(ConversationEventEmitter emitter, ConversationDTO snapshot) throws IOException {
        send(emitter, "snapshot", snapshot);
        send(emitter, "read", new ConversationReadDTO(snapshot.lastReadAt(), snapshot.position()));
    }

    private void send(ConversationEventEmitter emitter, String name, Object value) throws IOException {
        emitter.send(SseEmitter.event()
                .name(name)
                .data(json.writeValueAsString(value))
                .build());
    }

    @Override
    public void start() {
        running = true;
    }

    /** Ends each stream, so that the web server can stop. The clients connect to another server. */
    @Override
    public void stop() {
        running = false;
        open.values().forEach(streams -> streams.forEach(ConversationEventEmitter::complete));
        open.clear();
    }

    @Override
    public boolean isRunning() {
        return running;
    }
}
