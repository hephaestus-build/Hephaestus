package de.tum.cit.aet.hephaestus.accounts.identities.spi;

import de.tum.cit.aet.hephaestus.platform.web.OpenWireCode;

/** Family the integration belongs to. Used to gate practice availability per workspace. */
@OpenWireCode
public enum IntegrationFamily {
    SCM,
    MESSAGING,
    DOCUMENTATION,
    /** Team submissions do not gate practice availability. */
    SUBMISSION,
}
