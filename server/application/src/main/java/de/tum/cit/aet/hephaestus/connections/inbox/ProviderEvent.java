package de.tum.cit.aet.hephaestus.connections.inbox;

import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

/** A stored delivery. A replay keeps the original time of receipt and the sender that the receiver verified. */
@SuppressWarnings("ArrayRecordComponent") // The handler reads the payload once. No caller compares events.
@NamedInterface(name = "inbox", propagate = false)
public record ProviderEvent(String subject, Details details, byte[] payload, Instant receivedAt) {
    /** Reads the stored UTF-8 content and skips a leading byte order mark. */
    @SuppressWarnings(
            "PMD.PreserveStackTrace") // A cause would replace the inbox failure class in the failed events list.
    public String contentAsText() {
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

    /**
     * The provider and event of a subject, for logs: {@code github.acme.private-repo.push} becomes {@code github.push}.
     * The middle tokens name an owner, repository, team or channel, so they stay out of collected logs.
     */
    static String routeLabel(@Nullable String fullSubject) {
        String kind = toolOf(fullSubject).map(IntegrationKind::path).orElse("unknown");
        String event = fullSubject == null ? "" : fullSubject.substring(fullSubject.lastIndexOf('.') + 1);
        return event.matches("[A-Za-z0-9_~-]{1,64}") ? kind + "." + event : kind;
    }

    /**
     * The {@link IntegrationKind} that the first token names, ignoring case. Returns {@link Optional#empty()} for null,
     * blank, dot-less, or unknown prefixes.
     */
    public static Optional<IntegrationKind> toolOf(@Nullable String fullSubject) {
        if (fullSubject == null || fullSubject.isBlank()) {
            return Optional.empty();
        }
        int firstDot = fullSubject.indexOf('.');
        if (firstDot <= 0) {
            return Optional.empty();
        }
        String prefix = fullSubject.substring(0, firstDot);
        return Arrays.stream(IntegrationKind.values())
                .filter(kind -> kind.name().equalsIgnoreCase(prefix))
                .findFirst();
    }

    /** The source server stays on the event after the connection is gone. Older deliveries can lack it. */
    @NamedInterface(name = "inbox", propagate = false)
    public record Details(
            @Nullable String sourceServerUrl,
            @Nullable Sender sender,
            List<String> about,
            @Nullable String author,
            @Nullable String producer,
            Map<String, String> traceContext) {
        public Details {
            about = List.copyOf(about);
            traceContext = Map.copyOf(traceContext);
        }
    }

    /** The proof that a handler must check again against the current connection. */
    @JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "type")
    @JsonSubTypes({
        @JsonSubTypes.Type(value = Webhook.class, name = "WEBHOOK"),
        @JsonSubTypes.Type(value = Subscription.class, name = "SUBSCRIPTION")
    })
    @NamedInterface(name = "inbox", propagate = false)
    public sealed interface Sender permits Webhook, Subscription {}

    /** Only a group webhook has no project. The lifecycle comes from the locked connection at receipt. */
    @NamedInterface(name = "inbox", propagate = false)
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
    @NamedInterface(name = "inbox", propagate = false)
    public record Subscription(String route) implements Sender {}
}
