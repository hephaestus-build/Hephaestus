package de.tum.cit.aet.hephaestus.connections.integrations.github.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.integrations.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.integrations.CredentialBundle;
import de.tum.cit.aet.hephaestus.connections.integrations.HeldResources;
import de.tum.cit.aet.hephaestus.connections.integrations.ProviderResource;
import de.tum.cit.aet.hephaestus.connections.integrations.ProviderResource.ResourceType;
import de.tum.cit.aet.hephaestus.platform.security.ScmOrigin;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** An installation of a GitHub App. Its parent is the App, or {@code *} when the row does not prove which App. */
@Component
public class GitHubHeldResources implements HeldResources {
    private static final String ANY_APP = "*";

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.GITHUB;
    }

    @Override
    public List<ProviderResource> of(ConnectionConfig config, @Nullable CredentialBundle credential) {
        // A personal access token holds nothing at GitHub that Hephaestus created.
        if (!(config instanceof GitHubAppConfig installation) || installation.installationId() == null)
            return List.of();
        String id = installation.installationId().toString();
        Long app = installation.appId();
        return List.of(installation(
                ScmOrigin.of(installation.serverUrl()).orElseThrow(), app == null ? ANY_APP : app.toString(), id));
    }

    @Override
    public List<ProviderResource> lessExact(ProviderResource resource) {
        return resource.type() == ResourceType.INSTALLATION && !ANY_APP.equals(resource.parentId())
                ? List.of(installation(resource.origin(), ANY_APP, resource.resourceId()))
                : List.of();
    }

    @Override
    public boolean overlaps(ProviderResource owned, ProviderResource target) {
        return owned.type() == ResourceType.INSTALLATION
                && target.type() == ResourceType.INSTALLATION
                && owned.origin().equals(target.origin())
                && owned.resourceId().equals(target.resourceId())
                && (ANY_APP.equals(owned.parentId()) || ANY_APP.equals(target.parentId()));
    }

    /** The App removes its installation with its own key, so no stored credential does. */
    @Override
    public Optional<CredentialBundle> removalCredential(
            ProviderResource target, ConnectionConfig config, Supplier<Optional<CredentialBundle>> stored) {
        return Optional.empty();
    }

    private static ProviderResource installation(String origin, String app, String id) {
        return new ProviderResource(IntegrationKind.GITHUB, origin, ResourceType.INSTALLATION, app, id, null);
    }
}
