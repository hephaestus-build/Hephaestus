package de.tum.cit.aet.hephaestus.practices.dto;

import de.tum.cit.aet.hephaestus.practices.PracticeDefinition;
import de.tum.cit.aet.hephaestus.practices.model.PracticeState;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.UUID;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/** A draft or a definition saved beside a practice in use, and the caller's latest finished trial, if any. */
public record PracticeProposalDTO(
        @NonNull String slug,
        @NonNull String kind,
        @Nullable String groupSlug,
        @NonNull PracticeState state,
        @NonNull PracticeDefinition definition,
        @NonNull String versionId,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int versionNumber,
        @NonNull String expectedVersionId,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean tried,
        @Nullable UUID ownTrialId) {}
