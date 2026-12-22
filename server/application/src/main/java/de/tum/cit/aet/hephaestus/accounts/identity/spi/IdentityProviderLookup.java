package de.tum.cit.aet.hephaestus.accounts.identity.spi;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonSourceNamespace;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/** Read-only identity provider metadata. */
public interface IdentityProviderLookup {
    Optional<Provider> findById(long providerId);

    /** Facts for every referenced provider, or an error if any reference is missing. */
    Map<Long, Provider> requireByIds(Set<Long> providerIds);

    Optional<Provider> findByOrigin(IdentityProviderType type, String origin);

    Optional<Long> findId(IdentityProviderType type, String serverUrl);

    /** Every provider row of {@code type}, aliases of one server included. */
    List<Provider> findByType(IdentityProviderType type);

    /** Registration inherits restrictions from equivalent instances in the caller's transaction. */
    interface Registration {
        /** Retains the exact URL spelling that binds a source to its provider. */
        void ensureSource(PersonSourceNamespace namespace);

        /** Registers a sign-in namespace in the login resolver's independent transaction. */
        long registerIdentityProvider(IdentityProviderType type, String serverUrl);

        /** Creates a new provider for a mirror write. An existing row is a conflict. */
        long createIdentityProvider(IdentityProviderType type, String serverUrl);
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
