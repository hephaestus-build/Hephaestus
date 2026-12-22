package de.tum.cit.aet.hephaestus.connections.provider;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import java.util.Set;

/** The name that a message to a person gives a provider. */
@FunctionalInterface
public interface ProviderNames {
    String displayName(IntegrationKind kind);

    /** Kinds this deployment advertises, including those without a setup action. */
    interface Registered extends ProviderNames {
        Set<IntegrationKind> registeredKinds();
    }
}
