package de.tum.cit.aet.hephaestus.accounts.identities.spi;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonSourceNamespace;
import de.tum.cit.aet.hephaestus.platform.security.ServerAddress;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/** Read-only identity provider metadata. */
public interface IdentityProviderLookup {
    Optional<Provider> findById(long serverId);

    /** Facts for every referenced provider, or an error if any reference is missing. */
    Map<Long, Provider> requireByIds(Set<Long> serverIds);

    Optional<Provider> findByOrigin(IdentityProviderType type, String origin);

    Optional<Long> findId(IdentityProviderType type, String serverUrl);

    /** The ID of every provider row of {@code type}. */
    List<Long> findIdsByType(IdentityProviderType type);

    /** Server registration takes place in the caller’s transaction. */
    interface Registration {
        /** Binds the source to its server before the caller writes an identity. */
        void ensureSource(PersonSourceNamespace namespace);

        /** Registers a sign-in namespace in the login resolver's independent transaction. */
        long registerIdentityProvider(IdentityProviderType type, String serverUrl);

        /** Creates a new provider for a mirror write. An existing row is a conflict. */
        long createIdentityProvider(IdentityProviderType type, String serverUrl);
    }

    /** Whether the workspace has an active source at this provider origin. An OIDC issuer is no source. */
    interface WorkspaceSources {
        List<Source> activeSources(long workspaceId);

        record Source(long connectionId, IdentityProviderType type, ServerAddress server, String teamId) {
            public Source(long connectionId, IdentityProviderType type, String origin, String teamId) {
                this(connectionId, type, ServerAddress.of(origin), teamId);
            }

            public String origin() {
                return server.value();
            }
        }
    }

    record Provider(
            long id,
            IdentityProviderType type,
            ServerAddress server,
            @Nullable Long workspaceId) {
        public Provider(long id, IdentityProviderType type, String serverUrl, @Nullable Long workspaceId) {
            this(id, type, ServerAddress.forProvider(type.name(), serverUrl), workspaceId);
        }

        public String serverUrl() {
            return server.value();
        }

        public Provider(long id, IdentityProviderType type, String serverUrl) {
            this(id, type, serverUrl, null);
        }

        public boolean workspaceOnly() {
            return workspaceId != null;
        }

        public Optional<String> address() {
            return type.sourceOrigin(serverUrl());
        }
    }
}
