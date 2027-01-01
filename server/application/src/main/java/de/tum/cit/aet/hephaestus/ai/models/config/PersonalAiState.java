package de.tum.cit.aet.hephaestus.ai.models.config;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * Whether the signed-in person can start a personal AI conversation, in the order admission checks it. It states no
 * spend, cap or reset time: a real ask can still fail for capacity.
 */
@Schema(name = "PersonalAiState")
public enum PersonalAiState {
    /** The person has not chosen how Hephaestus may use AI. */
    CHOOSE_AI,
    /** The person turned AI off. */
    AI_OFF,
    /** The person has not confirmed that their AI choice also covers personal conversations. */
    CONFIRM_SCOPE,
    /** The scope is confirmed, but the instance has no eligible personal model within the choice, or no personal cap. */
    NOT_SET_UP,
    PERSONAL_LIMIT,
    ORGANIZATION_LIMIT,
    INSTALLATION_LIMIT,
    READY
}
