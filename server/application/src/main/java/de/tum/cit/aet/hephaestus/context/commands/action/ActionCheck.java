package de.tum.cit.aet.hephaestus.context.commands.action;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import java.time.Instant;
import java.util.UUID;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;

/**
 * One restore check of a live action, as its adapter sees it ({@link ActionAdapter#check}). It holds no fence and no
 * epoch: a check reads the provider and never writes to it.
 *
 * @param mayHaveWritten an attempt before the restore may have reached the provider, so a read that finds nothing does
 *     not prove that nothing is there
 */
public record ActionCheck(
        UUID id,
        @Nullable Long workspaceId,
        ActionKind kind,
        String idempotencyKey,
        String deliveryKey,
        JsonNode payload,
        @Nullable String readbackRef,
        @Nullable PersonIdentity nativeRecipient,
        Instant barrierHeldSince,
        boolean mayHaveWritten) {

    /** Decodes stored action content before a provider read. */
    public static <T> T decode(Supplier<T> read) {
        @Nullable T content;
        try {
            content = read.get();
        } catch (JacksonException | IllegalArgumentException unreadable) {
            // The parser's message can quote the stored content, so it does not travel with the refusal.
            content = null;
        }
        if (content == null) throw new UnreadableContent();
        return content;
    }

    static final class UnreadableContent extends RuntimeException {
        private static final long serialVersionUID = 1L;
    }
}
