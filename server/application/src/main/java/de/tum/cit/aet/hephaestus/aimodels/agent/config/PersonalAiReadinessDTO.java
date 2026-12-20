package de.tum.cit.aet.hephaestus.aimodels.agent.config;

import de.tum.cit.aet.hephaestus.agentruns.run.personal.PersonalReadiness;
import de.tum.cit.aet.hephaestus.core.exception.AccessForbiddenException;
import org.jspecify.annotations.NonNull;

/** The signed-in person's readiness for personal AI conversations, and nothing about the instance's budget. */
public record PersonalAiReadinessDTO(@NonNull PersonalAiState readiness) {
    static PersonalAiReadinessDTO from(PersonalReadiness readiness) {
        var state = switch (readiness) {
            case PERSON_UNAVAILABLE ->
                throw new AccessForbiddenException("Your account cannot use personal AI conversations now.");
            case CHOOSE_AI -> PersonalAiState.CHOOSE_AI;
            case AI_OFF -> PersonalAiState.AI_OFF;
            case CONFIRM_SCOPE -> PersonalAiState.CONFIRM_SCOPE;
            case NOT_SET_UP -> PersonalAiState.NOT_SET_UP;
            case READY -> PersonalAiState.READY;
        };
        return new PersonalAiReadinessDTO(state);
    }
}
