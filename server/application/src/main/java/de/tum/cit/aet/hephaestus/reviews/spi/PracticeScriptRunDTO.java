package de.tum.cit.aet.hephaestus.reviews.spi;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

@JsonInclude(JsonInclude.Include.ALWAYS)
public record PracticeScriptRunDTO(
        UUID jobId,
        int attempt,
        @Schema(type = "string", pattern = "^[1-9][0-9]*$") String practiceId,
        @Schema(type = "string", pattern = "^[1-9][0-9]*$") String practiceVersionId,
        ScriptRunStatus status,
        ScriptKind scriptKind,

        @Schema(
                description = "Why the run stopped. On a personal review it is absent when the stop can be"
                        + " about the candidate observation or an answer.")
        @Nullable
        ScriptStopReason stopReason,

        @Schema(
                description = "Why a run that stopped as OFF_FORMAT has no result, when the runner's counts or the"
                        + " built-in's contract prove it. Absent otherwise; then the stop reason stands alone.")
        @Nullable
        ScriptNoResultCause noResultCause,

        Instant finishedAt,
        @Nullable Long durationMs,

        @Schema(description = "The first line of the run's error. Absent when `errorWithheld` is true.") @Nullable
        String error,

        @Schema(
                description = "Whether Hephaestus does not show an error of this run, also when it has none. True"
                        + " on a personal review, and on a trial that did not read only the reader's own work. A"
                        + " trial of a team's work shows errors.")
        boolean errorWithheld,

        @Schema(
                description = "Model calls of the practice's review sessions, as the runner counted them. Not the calls"
                        + " the proxy billed: those are counted for the whole review. Absent when the runner did not"
                        + " record them.")
        @Nullable
        Integer reviewModelCalls) {

    /** The run without its error text. It says so for a run without an error too, so that nobody learns which it was. */
    public PracticeScriptRunDTO withoutError() {
        return new PracticeScriptRunDTO(
                jobId,
                attempt,
                practiceId,
                practiceVersionId,
                status,
                scriptKind,
                stopReason,
                noResultCause,
                finishedAt,
                durationMs,
                null,
                true,
                reviewModelCalls);
    }
}
