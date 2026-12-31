package de.tum.cit.aet.hephaestus.reviews.calibration.review.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** An empty string removes the note. */
public record CaseNoteDTO(
        @NotNull @Size(max = 4000) @Pattern(regexp = "[^\\x00]*")
        String note) {}
