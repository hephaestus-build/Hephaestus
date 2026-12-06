package de.tum.cit.aet.hephaestus.practices.review.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * What a trial's run used, so a benchmark can score it beside its outcome (ADR 0165, amendment of 2026-12-06). It holds
 * no work text. The trial itself carries its cost.
 *
 * @param requestedModel the model that the run's frozen route asked the provider for
 * @param recordedModels the distinct models of the trial's usage ledger rows, which can open before a provider answers
 * @param latencyMillis how long the run took, from its start to its end; null while it runs
 * @param calls the number of model calls
 * @param limitations what the capture of the reviewed work could not include, by kind
 */
public record TrialRunDTO(
        @Nullable String requestedModel,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<String> recordedModels,
        @Nullable Long latencyMillis,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long calls,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<TrialLimitationDTO> limitations) {}
