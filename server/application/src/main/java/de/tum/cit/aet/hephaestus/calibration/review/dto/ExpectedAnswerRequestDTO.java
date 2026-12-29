package de.tum.cit.aet.hephaestus.calibration.review.dto;

import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import jakarta.validation.constraints.NotNull;

public record ExpectedAnswerRequestDTO(@NotNull ResultOutcome outcome) {}
