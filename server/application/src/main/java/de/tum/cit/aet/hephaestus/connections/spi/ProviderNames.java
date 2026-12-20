package de.tum.cit.aet.hephaestus.connections.spi;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;

/** The name that a message to a person gives a provider. */
@FunctionalInterface
public interface ProviderNames {
    String displayName(IntegrationKind kind);
}
