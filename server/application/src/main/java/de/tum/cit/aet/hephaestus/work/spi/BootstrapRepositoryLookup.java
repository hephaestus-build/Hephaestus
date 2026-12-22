package de.tum.cit.aet.hephaestus.work.spi;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.provider.RepositoryIdentityLookup.RepositoryIdentity;
import java.util.Optional;

/** Resolves configured repositories with the bootstrap credential before their workspace exists. */
public interface BootstrapRepositoryLookup {
    IntegrationKind kind();

    Optional<RepositoryIdentity> resolve(String token, String fullPath);
}
