package de.tum.cit.aet.hephaestus.connections.provider;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import org.springframework.modulith.NamedInterface;

/**
 * A bean that carries out one {@link Capability} for one provider. The build and the server's start compare these
 * beans with each adapter's {@link Capabilities}. Both methods return constants, because the build calls them without
 * constructing the bean.
 */
@NamedInterface(name = "spi", propagate = false)
public interface CapabilityImplementation {
    IntegrationKind kind();

    Capability capability();
}
