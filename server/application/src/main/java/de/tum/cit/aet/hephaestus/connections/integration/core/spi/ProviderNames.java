package de.tum.cit.aet.hephaestus.connections.integration.core.spi;

import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationKind;

/** The name that a message to a person gives a provider. */
@FunctionalInterface
public interface ProviderNames {
    String displayName(IntegrationKind kind);
}
