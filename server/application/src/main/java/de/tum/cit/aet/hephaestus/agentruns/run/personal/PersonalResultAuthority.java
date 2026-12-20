package de.tum.cit.aet.hephaestus.agentruns.run.personal;

/** Whether a personal attempt may publish its result. */
public enum PersonalResultAuthority {
    AUTHORIZED,
    /** The account, its AI choice or its personal scope no longer allows the route: publish nothing. */
    CONSENT_CHANGED
}
