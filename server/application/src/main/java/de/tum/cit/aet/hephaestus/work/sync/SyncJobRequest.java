package de.tum.cit.aet.hephaestus.work.sync;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import org.jspecify.annotations.Nullable;

/** A request for one stored sync job. */
public record SyncJobRequest(
        long workspaceId,
        long connectionId,
        IntegrationKind kind,
        SyncJobType type,
        SyncJobTrigger trigger,
        @Nullable Long triggeredByAccountId) {}
