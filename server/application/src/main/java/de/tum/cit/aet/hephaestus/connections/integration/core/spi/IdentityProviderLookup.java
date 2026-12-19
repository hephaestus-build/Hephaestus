package de.tum.cit.aet.hephaestus.connections.integration.core.spi;

import de.tum.cit.aet.hephaestus.integration.core.connection.IdentityProviderType;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationKind;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/** Read-only identity provider metadata. */
public interface IdentityProviderLookup {
    Optional<Provider> findById(long providerId);

    Optional<Provider> findByOrigin(IdentityProviderType type, String origin);

    Optional<Long> findId(IdentityProviderType type, String serverUrl);

    /** Every provider row of {@code type}, aliases of one server included. */
    List<Provider> findByType(IdentityProviderType type);

    /** Registers the exact sign-in namespace in the caller's independent transaction. */
    interface Registration {
        long registerIdentityProvider(IdentityProviderType type, String serverUrl);
    }

    /** Whether the workspace has an active source at this provider origin. */
    interface WorkspaceSources {
        boolean hasActiveSourceInstance(long workspaceId, IntegrationKind kind, String origin);
    }

    record Provider(long id, IdentityProviderType type, String serverUrl) {
        /** Null for an OIDC issuer, which is no integration. */
        public @Nullable IntegrationKind kind() {
            return type.kind();
        }
    }
}
