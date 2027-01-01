package de.tum.cit.aet.hephaestus.context.commands.action;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

/**
 * One claimed attempt of an action, as its adapter sees it.
 *
 * @param attempt the number of this attempt, from 1
 * @param epoch the lease this attempt holds; every write of the attempt names it
 * @param writeStarted an earlier attempt of the same action may have reached the provider; the adapter must read back
 *     before it writes again
 * @param lookFirst nobody knows what the provider holds, and this revision started no write: the adapter of a post
 *     looks for an earlier effect, and writes unless it finds it. A look that gives no answer does not stop the write
 * @param fence call {@link Fence#beginWrite()} just before the provider call
 */
public record ActionAttempt(
        UUID id,
        @Nullable Long workspaceId,
        ActionKind kind,
        String idempotencyKey,
        String deliveryKey,
        JsonNode payload,
        int attempt,
        long epoch,
        boolean writeStarted,
        boolean lookFirst,
        @Nullable String readbackRef,
        Fence fence,
        @Nullable PersonIdentity nativeRecipient) {

    /** Commits, under the lease, that a write starts now. */
    @FunctionalInterface
    public interface Fence {
        /**
         * Records that the provider call starts. Returns false if the lease has gone or the action was cancelled.
         */
        default boolean beginWrite() {
            return beginWrite(() -> true);
        }

        /**
         * Checks the additional database proof after source admission and before the action is locked. Hold any proof
         * locks until the marker commits. The predicate must not call the provider. A false result denies the write.
         * If the attempt no longer holds the action, what the predicate wrote rolls back.
         */
        boolean beginWrite(BooleanSupplier additionalProof);
    }
}
