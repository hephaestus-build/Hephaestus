package de.tum.cit.aet.hephaestus.ai.models.config;

import de.tum.cit.aet.hephaestus.ai.models.run.personal.PersonalReadiness;
import de.tum.cit.aet.hephaestus.platform.web.errors.AccessForbiddenException;
import org.jspecify.annotations.NonNull;

/** The signed-in person's readiness for personal AI conversations, without any amounts. */
public record PersonalAiReadinessDTO(@NonNull PersonalAiState readiness) {
    public static PersonalAiReadinessDTO from(PersonalReadiness readiness) {
        var state = switch (readiness) {
            case PERSON_UNAVAILABLE ->
                throw new AccessForbiddenException("Your account cannot use personal AI conversations now.");
            case CHOOSE_AI -> PersonalAiState.CHOOSE_AI;
            case AI_OFF -> PersonalAiState.AI_OFF;
            case CONFIRM_SCOPE -> PersonalAiState.CONFIRM_SCOPE;
            case NOT_SET_UP -> PersonalAiState.NOT_SET_UP;
            case PERSONAL_LIMIT -> PersonalAiState.PERSONAL_LIMIT;
            case ORGANIZATION_LIMIT -> PersonalAiState.ORGANIZATION_LIMIT;
            case INSTALLATION_LIMIT -> PersonalAiState.INSTALLATION_LIMIT;
            case READY -> PersonalAiState.READY;
        };
        return new PersonalAiReadinessDTO(state);
    }
}
