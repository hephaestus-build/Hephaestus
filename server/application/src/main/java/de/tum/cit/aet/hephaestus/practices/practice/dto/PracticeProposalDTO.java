package de.tum.cit.aet.hephaestus.practices.practice.dto;

import de.tum.cit.aet.hephaestus.practices.contract.PracticeTrialState;
import de.tum.cit.aet.hephaestus.practices.practice.PracticeState;
import de.tum.cit.aet.hephaestus.practices.version.PracticeDefinition;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.UUID;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/**
 * A draft or a definition saved beside a practice in use.
 *
 * @param trialState whether the question of this definition was tried in this practice, whoever tried it, and whether
 *     a trial gave an answer. A change that leaves the question the same keeps it
 * @param ownTrialId the caller's newest trial in that state; absent when only other admins started one
 */
public record PracticeProposalDTO(
        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description = "Strong entity tag to send in If-Match for deletion")
        String etag,

        @NonNull String slug,
        @NonNull String kind,
        @Nullable String groupSlug,
        @NonNull PracticeState state,
        @NonNull PracticeDefinition definition,
        @NonNull String versionId,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int versionNumber,
        @NonNull String expectedVersionId,
        @NonNull PracticeTrialState trialState,
        @Nullable UUID ownTrialId) {}
