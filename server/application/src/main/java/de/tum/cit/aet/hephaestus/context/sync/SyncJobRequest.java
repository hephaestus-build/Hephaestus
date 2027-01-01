package de.tum.cit.aet.hephaestus.context.sync;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import org.jspecify.annotations.Nullable;

/** A request for one stored sync job. */
public record SyncJobRequest(
        long workspaceId,
        long connectionId,
        IntegrationKind kind,
        SyncJobType type,
        SyncJobTrigger trigger,
        @Nullable Long triggeredByAccountId) {}
