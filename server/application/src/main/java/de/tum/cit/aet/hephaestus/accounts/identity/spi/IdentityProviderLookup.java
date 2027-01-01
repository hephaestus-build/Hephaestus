package de.tum.cit.aet.hephaestus.accounts.identity.spi;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonSourceNamespace;
import de.tum.cit.aet.hephaestus.platform.security.ProviderNamespace;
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

    /** All registrations of this type at one of the requested origins, including retained aliases. */
    List<Provider> atOrigins(IdentityProviderType type, Set<String> origins);

    Optional<Long> findId(IdentityProviderType type, String serverUrl);

    /** The ID of every provider row of {@code type}, aliases of one server included. */
    List<Long> findIdsByType(IdentityProviderType type);

    /** Registration inherits restrictions from equivalent instances in the caller's transaction. */
    interface Registration {
        /** Retains the exact URL spelling that binds a source to its provider. */
        void ensureSource(PersonSourceNamespace namespace);

        /** Registers a sign-in namespace in the login resolver's independent transaction. */
        long registerIdentityProvider(IdentityProviderType type, String serverUrl);

        /** Creates a new provider for a mirror write. An existing row is a conflict. */
        long createIdentityProvider(IdentityProviderType type, String serverUrl);
    }

    /** Whether the workspace has an active source at this provider origin. An OIDC issuer is no source. */
    interface WorkspaceSources {
        List<Source> activeSources(long workspaceId);

        record Source(long connectionId, IdentityProviderType type, String origin, String teamId) {}
    }

    record Provider(
            long id,
            IdentityProviderType type,
            String serverUrl,
            @Nullable Long workspaceId) {
        public Provider(long id, IdentityProviderType type, String serverUrl) {
            this(id, type, serverUrl, null);
        }

        public boolean workspaceOnly() {
            return workspaceId != null;
        }

        public Optional<String> address() {
            if (type.sourceOrigin(serverUrl).isEmpty()) return Optional.empty();
            return Optional.of(ProviderNamespace.of(type.name(), serverUrl).orElse(serverUrl));
        }
    }
}
