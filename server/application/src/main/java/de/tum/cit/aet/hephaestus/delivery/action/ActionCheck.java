package de.tum.cit.aet.hephaestus.delivery.action;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

/**
 * One restore check of a live action, as its adapter sees it ({@link ActionAdapter#check}). It holds no fence and no
 * epoch: a check reads the provider and never writes to it.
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
        Instant barrierHeldSince) {}
