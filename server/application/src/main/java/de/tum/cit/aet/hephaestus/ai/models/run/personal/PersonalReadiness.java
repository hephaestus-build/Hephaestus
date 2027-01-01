package de.tum.cit.aet.hephaestus.ai.models.run.personal;

/** Where an account stands for personal conversations, in the order admission checks it. */
public enum PersonalReadiness {
    /** The account is not active, or a processing control stops its data. */
    PERSON_UNAVAILABLE,
    /** The person has not chosen how Hephaestus may use AI. */
    CHOOSE_AI,
    /** The person turned AI off. */
    AI_OFF,
    /** The person has not confirmed that their AI choice also covers personal conversations. */
    CONFIRM_SCOPE,
    /**
     * The instance has no eligible personal model within the choice, a personal cap is not set, or this server does not
     * run the agent runtime that makes the call.
     */
    NOT_SET_UP,
    PERSONAL_LIMIT,
    ORGANIZATION_LIMIT,
    INSTALLATION_LIMIT,
    READY
}
