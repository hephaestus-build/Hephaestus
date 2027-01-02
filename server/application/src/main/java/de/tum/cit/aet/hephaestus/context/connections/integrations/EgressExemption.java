package de.tum.cit.aet.hephaestus.context.connections.integrations;

public enum EgressExemption {
    OAUTH_CONTROL_PLANE,
    WEBHOOK_REGISTRATION,
    WEBHOOK_REDELIVERY,
    /** Carries out a call that its caller made. A gateway decides about the restore hold before it calls. */
    TRANSPORT,
}
