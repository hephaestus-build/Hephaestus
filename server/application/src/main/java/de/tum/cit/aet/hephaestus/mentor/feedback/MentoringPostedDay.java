package de.tum.cit.aet.hephaestus.mentor.feedback;

import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import java.time.LocalDate;

record MentoringPostedDay(
        @Schema(requiredMode = RequiredMode.REQUIRED) LocalDate day,
        @Schema(requiredMode = RequiredMode.REQUIRED) int count) {}
