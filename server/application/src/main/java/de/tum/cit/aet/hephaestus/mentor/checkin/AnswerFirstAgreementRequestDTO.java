package de.tum.cit.aet.hephaestus.mentor.checkin;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import org.jspecify.annotations.Nullable;

/** The person's one answer to the choices: each accepted item, and nothing for a declined one. */
@Schema(description = "Your answer to the choices. An item left out is declined; leaving out every item is Not now.")
public record AnswerFirstAgreementRequestDTO(
        @Nullable @Valid @Schema(description = "Accepts the weekly reflection at this schedule")
        ReflectionScheduleDTO weeklyReflection) {}
