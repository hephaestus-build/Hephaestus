package de.tum.cit.aet.hephaestus.context.connections.connection;

import de.tum.cit.aet.hephaestus.context.connections.contract.ConnectionProgress;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

@Schema(description = "How far Hephaestus has read the places of a connection")
public record ConnectionProgressDTO(
        @Nullable @Schema(description = "When the last successful sync finished; absent before the first one")
        Instant lastSuccessfulSyncAt,

        @NonNull IncludedProgressDTO included,

        @Nullable @Schema(description = "The sync that waits or runs now")
        ActiveSyncDTO activeJob) {

    @Schema(
            name = "IncludedProgress",
            description =
                    "What this connection reads: repositories, channels or collections. One of them can count in several"
                            + " numbers, so they do not add up to the total")
    public record IncludedProgressDTO(
            @NonNull Long total,

            @NonNull @Schema(description = "Those whose last sync reported an error")
            Long errored,

            @NonNull @Schema(description = "Those that no sync has completed yet")
            Long pending,

            @NonNull
            @Schema(
                    description =
                            "Those whose last sync is older than twice the scheduled interval; 0 without a regular schedule")
            Long stale) {}

    @Schema(name = "ActiveSync", description = "The sync of a connection that waits or runs")
    public record ActiveSyncDTO(
            @NonNull @Schema(description = "Job ID") Long id,

            @Schema(description = "What the job reads", requiredMode = Schema.RequiredMode.REQUIRED)
            ConnectionProgress.Work type,

            @NonNull @Schema(description = "PENDING while the job waits for a server")
            Status status,

            @Nullable @Schema(description = "When the job first started")
            Instant startedAt,

            @Nullable Integer itemsProcessed,

            @Nullable @Schema(description = "Absent while the total is not known")
            Integer itemsTotal,

            @Nullable @Schema(description = "One sentence that says what the job does")
            String currentStep) {
        public enum Status {
            PENDING,
            RUNNING
        }
    }

    static ConnectionProgressDTO from(ConnectionProgress.Progress progress) {
        var included = progress.included();
        var job = progress.activeJob();
        return new ConnectionProgressDTO(
                progress.lastSuccessfulSyncAt(),
                new IncludedProgressDTO(included.total(), included.errored(), included.pending(), included.stale()),
                job == null
                        ? null
                        : new ActiveSyncDTO(
                                job.id(),
                                job.work(),
                                job.running() ? ActiveSyncDTO.Status.RUNNING : ActiveSyncDTO.Status.PENDING,
                                job.startedAt(),
                                job.itemsProcessed(),
                                job.itemsTotal(),
                                job.currentStep()));
    }
}
