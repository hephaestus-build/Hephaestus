package de.tum.cit.aet.hephaestus.connections.inbox;

import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** A stored delivery. A replay keeps the original time of receipt and the sender that the receiver verified. */
@SuppressWarnings("ArrayRecordComponent") // The handler reads the payload once. No caller compares events.
public record ProviderEvent(String subject, Details details, byte[] payload, Instant receivedAt) {
    /** Reads the stored UTF-8 content and skips a leading byte order mark. */
    public String contentAsText() {
        return contentAsText(payload);
    }

    @SuppressWarnings(
            "PMD.PreserveStackTrace") // A cause would replace the inbox failure class in the failed events list.
    static String contentAsText(byte[] payload) {
        try {
            String content = StandardCharsets.UTF_8
                    .newDecoder()
                    .decode(ByteBuffer.wrap(payload))
                    .toString();
            return content.startsWith("\uFEFF") ? content.substring(1) : content;
        } catch (CharacterCodingException failure) {
            var unreadable = new PayloadParsingException("The payload is not UTF-8");
            unreadable.addSuppressed(failure);
            throw unreadable;
        }
    }

    /** The source server stays on the event after the connection is gone. An installation awaiting adoption has no organization server. */
    public record Details(
            @Nullable Long serverId,
            @Nullable String sourceServerUrl,
            @Nullable Sender sender,
            List<String> about,
            Map<String, String> traceContext,
            @Nullable Long connectionId) {
        public Details {
            about = List.copyOf(about);
            traceContext = Map.copyOf(traceContext);
        }
    }

    /** The sender that Connections checks before it calls a handler. */
    @JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "type")
    @JsonSubTypes({
        @JsonSubTypes.Type(value = Webhook.class, name = "WEBHOOK"),
        @JsonSubTypes.Type(value = Subscription.class, name = "SUBSCRIPTION")
    })
    public sealed interface Sender permits Webhook, Subscription {}

    /** Only a group webhook has no project. The lifecycle comes from the locked connection at receipt. */
    public record Webhook(
            String serverUrl,
            long workspaceId,
            long connectionId,
            long groupId,
            UUID registration,
            UUID hook,
            @Nullable Long projectId,
            long lifecycle)
            implements Sender {}

    /** The address of the subscription, without its secret. */
    public record Subscription(String route) implements Sender {}
}
