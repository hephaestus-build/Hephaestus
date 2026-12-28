package de.tum.cit.aet.hephaestus.practices.practice.dto;

import de.tum.cit.aet.hephaestus.practices.version.dto.ValidPracticeSlug;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import org.jspecify.annotations.NonNull;

@Schema(description = "A version to use for one practice")
public record PracticeTargetDTO(
        @NonNull @NotNull @ValidPracticeSlug String practiceSlug,

        @Schema(description = "The current version of the practice that the admin saw")
        @NonNull
        @NotNull
        @Pattern(regexp = ID)
        String expectedVersionId,

        @NonNull @NotNull @Pattern(regexp = ID) String versionId) {
    /** A positive number that a long holds. */
    public static final String ID = "[1-9][0-9]{0,17}";
}
