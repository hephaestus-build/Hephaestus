package de.tum.cit.aet.hephaestus.workflows.proxy;

import de.tum.cit.aet.hephaestus.workflows.catalog.LlmApiProtocol;
import de.tum.cit.aet.hephaestus.workflows.proxy.ProxyStreamingUtils.Body;
import de.tum.cit.aet.hephaestus.workflows.proxy.ProxyStreamingUtils.Part;
import de.tum.cit.aet.hephaestus.workflows.proxy.ProxyStreamingUtils.UpstreamIdleException;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.LongConsumer;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Reads a streamed call's token usage out of the SSE bytes on their way to the client. Without it a
 * streaming call would be unbillable, since the proxy returns as soon as it sees an SSE body.
 *
 * <p>Usage is cumulative. An intermediate report shows that the provider answered, but only
 * {@link #finalUsage()} measures the whole call. A disconnect can occur on either side of that report.
 *
 * <p>Anthropic reports input and cache buckets in message_start and cumulative updates in
 * message_delta. A partial update keeps the other buckets, also when the stream stops early.
 *
 * <p>Not thread-safe: one instance serves one call, whose request thread both feeds it each chunk and reads
 * {@link #observed()} once the stream has returned.
 */
final class ProxyStreamUsageTap implements Consumer<byte[]> {

    private static final Logger log = LoggerFactory.getLogger(ProxyStreamUsageTap.class);

    /** Bounds a provider that never sends a newline; far above any real SSE frame. */
    private static final int MAX_LINE_BYTES = 1024 * 1024;

    private static final byte[] DATA_PREFIX = "data:".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] USAGE_MARKER = "usage".getBytes(StandardCharsets.US_ASCII);
    /** Anthropic's {@code stop_reason} and OpenAI's {@code finish_reason}; the responses API's ride with usage. */
    private static final byte[] STOP_MARKER = "_reason".getBytes(StandardCharsets.US_ASCII);
    /**
     * The responses API's terminal events of a failed or an incomplete answer, which can carry no usage. An incomplete
     * answer's reason sits under {@code incomplete_details}, which the stop marker does not match.
     */
    private static final byte[] FAILED_MARKER = "response.failed".getBytes(StandardCharsets.US_ASCII);

    private static final byte[] INCOMPLETE_MARKER = "response.incomplete".getBytes(StandardCharsets.US_ASCII);
    private static final Set<String> TERMINAL_RESPONSES =
            Set.of("response.completed", "response.incomplete", "response.failed");

    private final ObjectMapper objectMapper;
    private final LlmApiProtocol protocol;
    private final ObjectNode anthropicUsage;

    private final ByteArrayOutputStream pending = new ByteArrayOutputStream(512);

    /** Set once a line outgrows the cap; cleared at the next newline so the stream resynchronises. */
    private boolean abandoningLine;

    @Nullable
    private ProxyTokenUsage observed;

    private @Nullable ProxyTokenUsage finalUsage;

    private boolean malformedUsage;

    private @Nullable String stopReason;

    private @Nullable LongConsumer firstEvent;

    /** Whether a content event arrived: text, reasoning or a tool call, not a role, an error or a comment. */
    private boolean content;

    private long sentAt = System.nanoTime();

    /** Written by the exchange's thread when the head arrives, read by the request thread for the first event. */
    private volatile boolean served = true;

    ProxyStreamUsageTap(ObjectMapper objectMapper, boolean responsesProtocol) {
        this(objectMapper, responsesProtocol ? LlmApiProtocol.OPENAI_RESPONSES : LlmApiProtocol.OPENAI_COMPLETIONS);
    }

    ProxyStreamUsageTap(ObjectMapper objectMapper, LlmApiProtocol protocol) {
        this.objectMapper = objectMapper;
        this.protocol = protocol;
        this.anthropicUsage = objectMapper.createObjectNode();
    }

    /** A review's first answer has one deadline. Comments and progress frames do not extend it. */
    static Flux<Part> endingBeforeFirstContent(
            Flux<Part> source, ObjectMapper objectMapper, LlmApiProtocol protocol, Duration limit) {
        return Flux.defer(() -> {
            var clock = Schedulers.parallel();
            long startedAt = clock.now(TimeUnit.NANOSECONDS);
            var firstContent = new ProxyStreamUsageTap(objectMapper, protocol);
            Mono<Long> rest = Mono.defer(() -> Mono.delay(
                    Duration.ofNanos(Math.max(0L, limit.toNanos() - (clock.now(TimeUnit.NANOSECONDS) - startedAt))),
                    clock));
            // Observe upstream chunks before they can wait behind a servlet write. The relay owns usage accounting.
            return source.doOnNext(part -> {
                        if (!firstContent.hasContent() && part instanceof Body chunk) {
                            firstContent.accept(chunk.bytes());
                        }
                    })
                    .timeout(
                            rest,
                            part -> firstContent.hasContent() ? Mono.never() : rest,
                            Flux.error(UpstreamIdleException::new));
        });
    }

    /**
     * Receives the nanoseconds from the request to the stream's first content event: the provider's first answer, after
     * any time in its queue. Only a served stream counts, as a failure that answers at once says nothing about a queue.
     * A role, an error or a comment can arrive at once from a provider or a gateway that serves nothing after it.
     */
    void onFirstContent(LongConsumer firstEvent) {
        this.firstEvent = firstEvent;
    }

    /** The request leaves now; a second one, such as a retry without our usage request, starts the clock again. */
    void sending() {
        sentAt = System.nanoTime();
        served = true;
        content = false;
    }

    /** Whether the stream carried any content event. */
    boolean hasContent() {
        return content;
    }

    /** No content and no usage: whatever the provider sent, it answered nothing. */
    boolean unanswered() {
        return !content && observed == null;
    }

    /** Nanoseconds since the request left. */
    long sinceSent() {
        return System.nanoTime() - sentAt;
    }

    void answered(boolean success) {
        served = success;
    }

    @Override
    public void accept(byte[] chunk) {
        int lineStart = 0;
        for (int i = 0; i < chunk.length; i++) {
            if (chunk[i] != '\n' && chunk[i] != '\r') {
                continue;
            }
            if (abandoningLine) {
                abandoningLine = false;
            } else {
                pending.write(chunk, lineStart, i - lineStart);
                handleLine(pending.toByteArray());
            }
            pending.reset();
            lineStart = i + 1;
        }
        if (abandoningLine) {
            return;
        }
        int remaining = chunk.length - lineStart;
        if (pending.size() + remaining > MAX_LINE_BYTES) {
            log.warn("Abandoning an SSE frame longer than {} bytes; its usage (if any) goes unread", MAX_LINE_BYTES);
            pending.reset();
            abandoningLine = true;
            return;
        }
        pending.write(chunk, lineStart, remaining);
    }

    /** The provider's final report, or {@code null} if the stream carried only partial counts or none. */
    @Nullable
    ProxyTokenUsage finalUsage() {
        return finalUsage;
    }

    private void handleLine(byte[] line) {
        int from = startsWith(line, DATA_PREFIX) ? DATA_PREFIX.length : -1;
        if (from >= 0 && !content && carriesContent(line, from)) {
            content = true;
            LongConsumer first = firstEvent;
            firstEvent = null;
            if (first != null && served) first.accept(System.nanoTime() - sentAt);
        }
        if (from < 0
                || !(contains(line, USAGE_MARKER)
                        || contains(line, STOP_MARKER)
                        || contains(line, FAILED_MARKER)
                        || contains(line, INCOMPLETE_MARKER))) {
            return;
        }
        try {
            JsonNode event = objectMapper.readTree(new String(line, from, line.length - from, StandardCharsets.UTF_8));
            if (!event.isObject()) {
                return;
            }
            String reason = ModelStopReason.of(event, protocol);
            if (reason != null) {
                stopReason = reason;
            }
            if (protocol == LlmApiProtocol.ANTHROPIC_MESSAGES) {
                String type = event.path("type").asString("");
                JsonNode usage = switch (type) {
                    case "message_start" -> event.path("message").path("usage");
                    case "message_delta" -> event.path("usage");
                    default -> null;
                };
                if (usage != null && usage.isObject()) {
                    ObjectNode merged = anthropicUsage.deepCopy();
                    for (String field : new String[] {
                        "input_tokens", "output_tokens", "cache_read_input_tokens", "cache_creation_input_tokens"
                    }) {
                        if (usage.hasNonNull(field)) merged.set(field, usage.get(field));
                    }
                    ProxyTokenUsage parsed =
                            ProxyTokenUsage.from(objectMapper.createObjectNode().set("usage", merged), protocol);
                    anthropicUsage.setAll(merged);
                    observed = parsed;
                    if (type.equals("message_delta") && reason != null && usage.hasNonNull("output_tokens"))
                        finalUsage = parsed;
                }
                return;
            }
            boolean responsesProtocol = protocol == LlmApiProtocol.OPENAI_RESPONSES;
            // The Responses API nests usage under the response envelope.
            ProxyTokenUsage parsed = ProxyTokenUsage.from(event, responsesProtocol);
            if (parsed == null) {
                parsed = ProxyTokenUsage.from(event.get("response"), responsesProtocol);
            }
            if (parsed != null) {
                observed = parsed;
                if (responsesProtocol) {
                    if (TERMINAL_RESPONSES.contains(event.path("type").asString(""))) finalUsage = parsed;
                } else {
                    // Some providers send usage with the finish reason instead of a separate usage chunk.
                    JsonNode choices = event.path("choices");
                    if (stopReason != null || (choices.isArray() && choices.isEmpty())) finalUsage = parsed;
                }
            }
        } catch (RuntimeException e) {
            malformedUsage = true;
            // The type only: a parser's message quotes the frame, which carries the model's answer.
            log.debug(
                    "Unparseable SSE frame while looking for usage: {}",
                    e.getClass().getName());
        }
    }

    /** Read only until the first content event, which is one or two events into a stream. */
    private boolean carriesContent(byte[] line, int from) {
        int start = from;
        while (start < line.length && line[start] == ' ') start++;
        if (start >= line.length || line[start] != '{') return false;
        try {
            JsonNode event =
                    objectMapper.readTree(new String(line, start, line.length - start, StandardCharsets.UTF_8));
            return switch (protocol) {
                case ANTHROPIC_MESSAGES -> event.path("type").asString("").equals("content_block_delta");
                case OPENAI_RESPONSES -> {
                    String type = event.path("type").asString("");
                    yield type.startsWith("response.") && type.endsWith(".delta");
                }
                default -> {
                    for (JsonNode choice : event.path("choices")) {
                        JsonNode delta = choice.path("delta");
                        for (String field : new String[] {"content", "reasoning_content", "reasoning"})
                            if (!delta.path(field).asString("").isEmpty()) yield true;
                        if (!delta.path("tool_calls").isEmpty()
                                || !choice.path("text").asString("").isEmpty()) yield true;
                    }
                    yield false;
                }
            };
        } catch (RuntimeException unreadable) {
            return false;
        }
    }

    /** The last usage the stream reported, or {@code null} when it reported none. */
    @Nullable
    ProxyTokenUsage observed() {
        return observed;
    }

    /** The last stop reason the stream reported, or {@code null} when it reported none. */
    @Nullable
    String stopReason() {
        return stopReason;
    }

    boolean hasMalformedUsage() {
        return malformedUsage;
    }

    private static boolean startsWith(byte[] line, byte[] prefix) {
        if (line.length < prefix.length) {
            return false;
        }
        for (int i = 0; i < prefix.length; i++) {
            if (line[i] != prefix[i]) {
                return false;
            }
        }
        return true;
    }

    private static boolean contains(byte[] line, byte[] marker) {
        outer:
        for (int i = 0; i + marker.length <= line.length; i++) {
            for (int j = 0; j < marker.length; j++) {
                if (line[i + j] != marker[j]) {
                    continue outer;
                }
            }
            return true;
        }
        return false;
    }
}
