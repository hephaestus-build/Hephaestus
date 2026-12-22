package de.tum.cit.aet.hephaestus.connections.provider;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import java.util.Optional;
import org.springframework.modulith.NamedInterface;

/** Reads a repository's provider-reported identity without creating or changing its mirror. */
@NamedInterface(name = "spi", propagate = false)
public interface RepositoryIdentityLookup {
    IntegrationKind kind();

    /** External lookup; callers must recheck the connection before a subsequent local write. */
    Optional<RepositoryIdentity> resolve(long workspaceId, String fullPath);

    record RepositoryIdentity(long nativeId, String fullPath) {
        public RepositoryIdentity {
            if (nativeId <= 0) throw new IllegalArgumentException("A repository requires a positive provider ID");
        }
    }
}
