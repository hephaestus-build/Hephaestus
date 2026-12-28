package de.tum.cit.aet.hephaestus.practices.practice.dto;

import de.tum.cit.aet.hephaestus.practices.version.Publication.Expectation;
import de.tum.cit.aet.hephaestus.practices.version.dto.ValidPracticeSlug;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

@Schema(description = "A version to publish for one practice")
public record PublishTargetDTO(
        @NonNull @NotNull @ValidPracticeSlug String practiceSlug,

        @Schema(description = "The current version of the practice that the admin saw")
        @NonNull
        @NotNull
        @Pattern(regexp = PracticeTargetDTO.ID)
        String expectedVersionId,

        @NonNull @NotNull @Pattern(regexp = PracticeTargetDTO.ID)
        String versionId,

        @Schema(
                description = "Whether the practice still expects the same. Required if the version needs it"
                        + " (needsExpectation), and ignored otherwise")
        @Nullable
        Expectation expectation,

        @Schema(
                description = "Why, in at most 1,000 characters. Required with expectation. Do not name people,"
                        + " because the workspace keeps this reason even after your account is deleted.")
        @Nullable
        String reason) {}
