package de.tum.cit.aet.hephaestus.connections.provider;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.Capabilities;
import de.tum.cit.aet.hephaestus.connections.api.Capability;

/**
 * A bean that carries out one {@link Capability} for one provider. The build and the server's start compare these
 * beans with each adapter's {@link Capabilities}. Both methods return constants, because the build calls them without
 * constructing the bean.
 */
public interface CapabilityImplementation {
    IntegrationKind kind();

    Capability capability();
}
