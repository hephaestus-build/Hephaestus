package de.tum.cit.aet.hephaestus.practices.practice.dto;

import de.tum.cit.aet.hephaestus.practices.version.Publication.Expectation;
import de.tum.cit.aet.hephaestus.practices.version.Publication.TestState;
import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

@Schema(description = "A published version. The practice still uses its current version")
public record PublishedPracticeVersionDTO(
        @NonNull String practiceSlug,
        @NonNull String versionId,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int versionNumber,
        @NonNull TestState testState,

        @Schema(
                description =
                        "The stored answer about the expectation, which can differ from the request when the version"
                                + " was published before. Null when no answer is stored")
        @Nullable
        Expectation expectation) {}
