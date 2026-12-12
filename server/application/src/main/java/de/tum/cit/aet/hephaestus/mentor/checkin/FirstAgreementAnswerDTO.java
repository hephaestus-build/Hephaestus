package de.tum.cit.aet.hephaestus.mentor.checkin;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/** What one answer saved, all in one transaction. */
public record FirstAgreementAnswerDTO(
        @NonNull @Schema(description = "When you answered") Instant answeredAt,

        @Nullable
        @Schema(
                description = "The weekly reflection, when you accepted it: the new one, or the one that was already"
                        + " running. A save of the choices never adds a weekly reflection while one is running.")
        CheckInDTO weeklyReflection) {}
