package de.tum.cit.aet.hephaestus;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunHold;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/** Work and service clocks at one observation, without item, account or conversation content. */
record ServerOperationsDTO(
        @NonNull Instant asOf,
        @NonNull List<WorkspaceFlow> workspaces,
        @NonNull List<ReviewDay> days,
        @NonNull List<Stage> stages,
        @NonNull List<Model> models,
        @NonNull List<Pool> pools,
        @NonNull List<Inbox> inboxes,
        @Nullable Sandboxes sandboxes,
        @Nullable Long databaseBytes,
        @Nullable Long volumeBytes,
        @Nullable Instant lastBackupAt) {

    @Schema(name = "ServerWorkspaceFlow")
    record WorkspaceFlow(
            @NonNull Long workspaceId,
            @NonNull String name,
            @NonNull Boolean reviewModelAssigned,
            @Nullable Instant lastRequestAt,
            @Nullable Instant lastCompletedAt,
            @Nullable Instant lastFeedbackAt,
            @NonNull List<Hour> hours,
            @NonNull List<ReviewDay> days,
            @NonNull List<Stage> stages,
            @NonNull List<Hold> holds,
            @NonNull List<Run> longest) {}

    @Schema(name = "ServerHour")
    record Hour(
            @NonNull Instant start,
            @NonNull Long arrived,
            @NonNull Long finished,
            @NonNull Long failed,
            @NonNull Long other,
            @NonNull Long open) {}

    @Schema(name = "ServerReviewDay")
    record ReviewDay(
            @NonNull Instant start,
            @NonNull Long requested,
            @NonNull Long completed,
            @NonNull Long failed,
            @Nullable Double medianSeconds,
            @Nullable Double waitSeconds,
            @NonNull BigDecimal confirmedUsd,
            @NonNull Long calls,
            @NonNull Long unmeasured) {}

    @Schema(name = "ServerStage")
    record Stage(
            @NonNull String stage,
            @NonNull Long active,
            @Nullable Instant since,
            @Nullable Double typical,
            @Nullable Double slow,
            @NonNull Boolean delayed) {}

    @Schema(name = "ServerHold")
    record Hold(
            @NonNull String cause,
            @NonNull Long amount,
            @Nullable Instant oldest) {}

    @Schema(name = "ServerRun")
    record Run(
            @NonNull ReviewKind kind,
            @NonNull String stage,
            @NonNull Instant since,
            @NonNull Instant requestedAt,
            @NonNull Boolean delayed,
            @Nullable AgentRunHold hold,
            @NonNull Integer attempt,
            @Nullable BigDecimal confirmedUsd,
            @Nullable QueueEntry queueEntry) {}

    @Schema(name = "ServerQueueEntry")
    record QueueEntry(
            @NonNull String workspaceSlug, @NonNull UUID jobId) {}

    @Schema(name = "ServerModel")
    record Model(
            @Nullable Long modelId,
            @NonNull String name,
            @NonNull Long calls,
            @NonNull Long failed,
            @Nullable Double medianSeconds,
            @Nullable Instant lastFailureAt) {}

    @Schema(name = "ServerPool")
    record Pool(
            @NonNull String name,
            @NonNull Long waiting,
            @NonNull Long active,
            @Nullable Instant oldest) {}

    @Schema(name = "ServerInbox")
    record Inbox(
            @NonNull Long workspaceId,
            @NonNull IntegrationKind provider,
            @NonNull Long received,
            @NonNull Long pending,
            @NonNull Long failed,
            @Nullable Instant oldest,
            @Nullable Double medianSeconds,
            @Nullable Instant lastEventAt,
            @Nullable Instant syncedAt) {}

    @Schema(name = "ServerSandboxes")
    record Sandboxes(@NonNull Integer used, @NonNull Integer limit) {}
}
