package de.tum.cit.aet.hephaestus.delivery.action;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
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
        boolean mayHaveWritten) {}
