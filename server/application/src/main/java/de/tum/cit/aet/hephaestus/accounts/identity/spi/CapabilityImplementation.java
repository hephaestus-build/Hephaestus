package de.tum.cit.aet.hephaestus.accounts.identity.spi;

/**
 * A bean that carries out one {@link Capability} for one provider. The build and the server's start compare these
 * beans with the capabilities that each adapter declares. Both methods return constants, because the build calls them
 * without constructing the bean.
 */
public interface CapabilityImplementation {
    IntegrationKind kind();

    Capability capability();
}
