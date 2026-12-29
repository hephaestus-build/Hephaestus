package de.tum.cit.aet.hephaestus.practices.catalog.dto;

import de.tum.cit.aet.hephaestus.practices.practice.dto.PracticeTargetDTO;
import de.tum.cit.aet.hephaestus.practices.version.ClosedPracticeInput;
import de.tum.cit.aet.hephaestus.practices.version.Publication.Expectation;
import de.tum.cit.aet.hephaestus.practices.version.dto.ValidPracticeSlug;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/** The preview ETag identifies the candidate. A release has no workspace version ID until it is accepted. */
public record PracticeReleaseTargetDTO(
        @NonNull @NotNull @ValidPracticeSlug String practiceSlug,

        @NonNull @NotNull @Pattern(regexp = PracticeTargetDTO.ID)
        String expectedVersionId,

        @Nullable Expectation expectation,
        @Nullable String reason)
        implements ClosedPracticeInput {}
