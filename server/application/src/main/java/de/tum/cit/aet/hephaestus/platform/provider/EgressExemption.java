package de.tum.cit.aet.hephaestus.platform.provider;

public enum EgressExemption {
    OAUTH_CONTROL_PLANE,
    WEBHOOK_REGISTRATION,
    WEBHOOK_REDELIVERY,
    OPERATOR_ALERT,
    /** Carries out a call that its caller made. A gateway decides about Silent Mode before it calls. */
    TRANSPORT,
}
