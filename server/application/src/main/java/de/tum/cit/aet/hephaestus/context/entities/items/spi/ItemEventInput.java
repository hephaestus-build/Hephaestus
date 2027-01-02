package de.tum.cit.aet.hephaestus.context.entities.items.spi;

import de.tum.cit.aet.hephaestus.context.connections.integrations.EventType;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/**
 * One occasion on an item. It carries the exact evidence version, or, when the source cannot pin one yet, no version
 * and a pending fence: an opaque value the source composes from the state it stored at the occasion. The source pins
 * the version later only while its fence is unchanged; core only stores and compares it.
 *
 * @param evidence the source's own JSON record of the occasion, retained with it; core reads only its
 *     {@code participants}, with each mirror user id and exact native identity, to find it when a person is erased
 * @param sourceKey the provider event's own identity; a second occasion of this name with the same key is the same
 *     event delivered again and records nothing
 * @param occurredAt when the act happened, as the provider dates exactly this act; null if the provider gives no such
 *     time. The last update of the work is not such a time
 * @param providerTime when the provider dates work that no webhook named: what a sync found, or what a webhook showed
 *     beside its own event. It decides whether the work is too late for a review; null for any other work
 * @param part the part of the item that the occasion is about, such as one review; null for the item as a whole
 * @param onBehalfOfUserId the person for whom the actor acted, such as the owner of a token that an app used; null if
 *     the provider names nobody
 * @param changes what the occasion changed, at most {@link #MAX_CHANGES}
 */
public record ItemEventInput(
        long workspaceId,
        long itemId,
        EventType name,
        @Nullable String itemVersion,
        @Nullable String pendingFence,
        @Nullable Instant occurredAt,
        FoundBy foundBy,
        @Nullable Long actorUserId,
        @Nullable Long requestedById,
        @Nullable String evidence,
        @Nullable String sourceKey,
        @Nullable ProviderTime providerTime,
        @Nullable Part part,
        @Nullable Long onBehalfOfUserId,
        List<ItemEventChange> changes) {
    /** @param actedAt when the act happened at the provider, or null if the provider does not say */
    public record ProviderTime(@Nullable Instant actedAt) {}

    /**
     * A part of an item.
     *
     * @param type a common name, such as {@code review}, or a name of one tool, such as {@code figma.node}
     * @param key unique for the type in the item, at most {@link #MAX_KEY_BYTES} as UTF-8
     */
    public record Part(String type, String key) {
        /** The unique indexes hold the key, and PostgreSQL limits the bytes of an index entry. */
        public static final int MAX_KEY_BYTES = 1024;

        private static final Pattern TYPE = Pattern.compile("[a-z][a-z0-9_]*(\\.[a-z][a-z0-9_]*)?");

        public Part {
            if (type.length() > 64
                    || !TYPE.matcher(type).matches()
                    || key.isBlank()
                    || key.getBytes(StandardCharsets.UTF_8).length > MAX_KEY_BYTES)
                throw new IllegalArgumentException("Invalid part of an item");
        }
    }

    /** The largest retained evidence, as UTF-8. A source does not retain a larger record and never truncates one. */
    public static final int MAX_EVIDENCE_BYTES = 1024 * 1024;

    public static final int MAX_CHANGES = 1000;

    /** An occasion about the item as a whole. */
    public ItemEventInput(
            long workspaceId,
            long itemId,
            EventType name,
            @Nullable String itemVersion,
            @Nullable String pendingFence,
            @Nullable Instant occurredAt,
            FoundBy foundBy,
            @Nullable Long actorUserId,
            @Nullable Long requestedById,
            @Nullable String evidence,
            @Nullable String sourceKey,
            @Nullable ProviderTime providerTime) {
        this(
                workspaceId,
                itemId,
                name,
                itemVersion,
                pendingFence,
                occurredAt,
                foundBy,
                actorUserId,
                requestedById,
                evidence,
                sourceKey,
                providerTime,
                null,
                null,
                List.of());
    }

    public ItemEventInput(
            long workspaceId,
            long itemId,
            EventType name,
            @Nullable String itemVersion,
            @Nullable String pendingFence,
            @Nullable Instant occurredAt,
            FoundBy foundBy,
            @Nullable Long actorUserId,
            @Nullable Long requestedById) {
        this(
                workspaceId,
                itemId,
                name,
                itemVersion,
                pendingFence,
                occurredAt,
                foundBy,
                actorUserId,
                requestedById,
                null,
                null,
                null);
    }

    public ItemEventInput(
            long workspaceId,
            long itemId,
            EventType name,
            @Nullable String itemVersion,
            @Nullable String pendingFence,
            @Nullable Instant occurredAt,
            FoundBy foundBy,
            @Nullable Long actorUserId,
            @Nullable Long requestedById,
            @Nullable String evidence) {
        this(
                workspaceId,
                itemId,
                name,
                itemVersion,
                pendingFence,
                occurredAt,
                foundBy,
                actorUserId,
                requestedById,
                evidence,
                null,
                null);
    }

    public ItemEventInput(
            long workspaceId,
            long itemId,
            EventType name,
            String itemVersion,
            @Nullable Instant occurredAt,
            FoundBy foundBy,
            @Nullable Long actorUserId,
            @Nullable Long requestedById) {
        this(
                workspaceId,
                itemId,
                name,
                itemVersion,
                null,
                occurredAt,
                foundBy,
                actorUserId,
                requestedById,
                null,
                null,
                null);
    }

    public ItemEventInput {
        changes = List.copyOf(changes);
        // A provider's occasion is found by its webhook or a sync; Hephaestus itself asks only for what is
        // still owed and for work that closes an edited issue. No provider latency measure counts these.
        if ((foundBy == FoundBy.SCHEDULE
                        ? !name.equals(EventType.CARRIED) && !name.equals(EventType.CLOSED_ISSUE_EDITED)
                        : foundBy != FoundBy.WEBHOOK && foundBy != FoundBy.SYNC)
                || workspaceId <= 0
                || itemId <= 0
                || (itemVersion == null) == (pendingFence == null)
                || (itemVersion != null && (itemVersion.isBlank() || itemVersion.length() > 1024))
                || (pendingFence != null && (pendingFence.isBlank() || pendingFence.length() > 1024))
                || (actorUserId != null && actorUserId <= 0)
                || (requestedById != null && requestedById <= 0)
                || (onBehalfOfUserId != null && onBehalfOfUserId <= 0)
                || changes.size() > MAX_CHANGES
                || (evidence != null && !fits(evidence))
                || (sourceKey != null && (sourceKey.isBlank() || sourceKey.length() > 512)))
            throw new IllegalArgumentException("Invalid item event");
    }

    /** The same occasion, about one part of the item, or about the whole item. */
    public ItemEventInput about(@Nullable Part about) {
        return new ItemEventInput(
                workspaceId,
                itemId,
                name,
                itemVersion,
                pendingFence,
                occurredAt,
                foundBy,
                actorUserId,
                requestedById,
                evidence,
                sourceKey,
                providerTime,
                about,
                onBehalfOfUserId,
                changes);
    }

    /** The same occasion, with what it changed and the person for whom the actor acted. */
    public ItemEventInput changing(@Nullable Long actedForUserId, List<ItemEventChange> changed) {
        return new ItemEventInput(
                workspaceId,
                itemId,
                name,
                itemVersion,
                pendingFence,
                occurredAt,
                foundBy,
                actorUserId,
                requestedById,
                evidence,
                sourceKey,
                providerTime,
                part,
                actedForUserId,
                changed);
    }

    /** Whether {@code evidence} is a record core can retain: not blank and at most {@link #MAX_EVIDENCE_BYTES}. */
    public static boolean fits(String evidence) {
        return !evidence.isBlank() && evidence.getBytes(StandardCharsets.UTF_8).length <= MAX_EVIDENCE_BYTES;
    }

    /**
     * The evidence of an occasion whose record is not kept, stating why: it holds no words and names no person. Core
     * writes it when evidence is erased or its item is removed; a source writes it when it could not keep the
     * record, for example {@code SIZE_LIMIT}.
     */
    public static String unretained(String reason) {
        if (!reason.matches("[A-Z][A-Z_]{0,47}")) throw new IllegalArgumentException("Invalid unretained reason");
        return "{\"" + UNRETAINED + "\":\"" + reason + "\"}";
    }

    /** The one key of {@link #unretained} evidence. */
    public static final String UNRETAINED = "unretained";

    public static final String ERASED = "ERASED";
    public static final String REMOVED = "REMOVED";
}
