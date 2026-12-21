package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonSourceNamespace;
import de.tum.cit.aet.hephaestus.platform.security.ScmOrigin;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Source-only people need a namespace even when nobody logs in through that provider. */
@Component
@RequiredArgsConstructor
public class SourceProviderNamespaces {
    private final IdentityProviderRepository providers;
    private final PersonDataCopyFence copies;
    private final IdentityProviderLookup.Registration registration;

    /**
     * Waits for the copy fence that {@link #ensure} takes. A caller that may register a namespace, such as a connection
     * activation, calls this before it locks a workspace or connection row. The copy fence comes before every row, in
     * the order that {@code ProviderSyncLocks} states.
     * An erasure admission holds the copy fence while it waits for a person's key, and a member sync holds that key while
     * it waits for the connection, so a connection held first can close a cycle with them.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void holdBeforeConnection() {
        copies.holdForCapture();
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void ensure(IntegrationKind kind, ConnectionConfig config) {
        var namespace = PersonSourceNamespace.from(kind.name(), configuredUrl(config))
                .orElseThrow(() -> new IllegalStateException("An active source requires its exact provider instance"));
        registration.ensureSource(namespace);
    }

    /** Existing provider aggregate for a mirror write that keeps its JPA association. */
    @Transactional(readOnly = true)
    public Optional<IdentityProvider> findForMirror(IdentityProviderType type, String serverUrl) {
        return providers.findByTypeAndServerUrl(type, serverUrl);
    }

    @Transactional(readOnly = true)
    public boolean isMirrorProvider(long providerId, IdentityProviderType type, String serverUrl) {
        return providers
                .findByTypeAndServerUrl(type, serverUrl)
                .filter(provider -> Objects.equals(provider.getId(), providerId))
                .isPresent();
    }

    /** Existing provider aggregate for a mirror write already bound to its provider id. */
    @Transactional(readOnly = true)
    public Optional<IdentityProvider> findForMirror(long providerId) {
        return providers.findById(providerId);
    }

    /** Resolves the association in the current writer's persistence context, including REQUIRES_NEW writers. */
    @Transactional(readOnly = true)
    public IdentityProvider referenceForMirror(long providerId) {
        return providers.getReferenceById(providerId);
    }

    public static @Nullable String configuredUrl(ConnectionConfig config) {
        return switch (config) {
            case ConnectionConfig.GitHubAppConfig c -> c.serverUrl();
            case ConnectionConfig.GitHubPatConfig c -> c.serverUrl();
            case ConnectionConfig.GitLabConfig c -> c.serverUrl();
            case ConnectionConfig.SlackConfig ignored -> null;
            case ConnectionConfig.FigmaConfig ignored -> null;
            case ConnectionConfig.OutlineConfig c -> c.serverUrl();
        };
    }

    /** The canonical origin of the provider namespace recorded for this connection. */
    public static Optional<String> originOf(IntegrationKind kind, ConnectionConfig config) {
        return PersonSourceNamespace.from(kind.name(), configuredUrl(config))
                .flatMap(namespace -> ScmOrigin.of(namespace.serverUrl()));
    }
}
