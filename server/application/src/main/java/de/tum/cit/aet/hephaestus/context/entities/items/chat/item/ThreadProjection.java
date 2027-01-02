package de.tum.cit.aet.hephaestus.context.entities.items.chat.item;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.node.ObjectNode;

/** Chat-domain records supplied by the provider that owns the thread and its consent. */
public interface ThreadProjection {
    /** Streams all permitted messages from this workspace; no review history window applies. */
    void forEachWorkspaceMessage(long workspaceId, Consumer<ObjectNode> consumer);

    /** The message still passes the source owner's consent, participant and erasure gates. */
    boolean isMessageReadable(long workspaceId, String channelId, String messageTs);

    /**
     * The Slack threads the requesting developer participated in, from channels whose consent is
     * {@code ACTIVE}, non-tombstoned messages only. Wrapped in the untrusted-content quarantine envelope.
     *
     * @param developerId the conversation-chat requester's account id
     * @param readable the threads of {@link #participated} that the developer can open now
     */
    ObjectNode buildPayload(long workspaceId, long developerId, Set<Long> readable);

    /** The threads that {@link #buildPayload} selects from: the developer wrote in each of them. */
    List<Long> participated(long workspaceId, long developerId);

    /** The complete thread; authors remain distinct and no participant-specific verdict view is created. */
    ObjectNode threadPayload(long workspaceId, String teamId, String channelId, String threadTs);

    /** Readability is separate from the payload so withholding never looks like an empty conversation. */
    ThreadReadability threadReadability(long workspaceId, String teamId, String channelId, String threadTs);

    enum ThreadReadability {
        /** The payload marks the words of each author who chose No AI as left out, and holds every other turn. */
        READABLE,
        /** The channel, or one author by opt-out or erasure, closes the thread, or every author chose No AI. */
        CONSENT_NOT_ACTIVE,
        /** A turn's earlier words were erased again after a restore, and its current words are not stored yet. */
        WORDS_ERASED,
        NOT_FOUND,
    }

    @Nullable
    Instant sourceEffectiveAt(@Nullable String sourceEventId);
}
