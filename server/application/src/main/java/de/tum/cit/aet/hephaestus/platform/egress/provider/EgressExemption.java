package de.tum.cit.aet.hephaestus.platform.egress.provider;

public enum EgressExemption {
    OAUTH_CONTROL_PLANE,
    WEBHOOK_REGISTRATION,
    WEBHOOK_REDELIVERY,
    /** Carries out a call that its caller made. A gateway decides about Silent Mode before it calls. */
    TRANSPORT,
}
