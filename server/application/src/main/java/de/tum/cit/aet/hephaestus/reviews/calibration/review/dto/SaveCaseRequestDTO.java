package de.tum.cit.aet.hephaestus.reviews.calibration.review.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.jspecify.annotations.Nullable;

/** The practice determines which sources to capture. Saving a case starts no test. */
public record SaveCaseRequestDTO(
        @NotNull @Valid StartTrialRequestDTO trial,

        @Nullable @Size(max = 4000) @Pattern(regexp = "[^\\x00]*")
        String note) {}
