package de.tum.cit.aet.hephaestus.connections.scm.github.connect;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.ApiCredentialProvider.CredentialBundle;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResourceAdapter.Resource;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResourceAdapter.ResourceType;
import de.tum.cit.aet.hephaestus.connections.repair.HeldResources;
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
    public List<Resource> of(
            @Nullable String instanceKey, ConnectionConfig config, @Nullable CredentialBundle credential) {
        // A personal access token holds nothing at GitHub that Hephaestus created.
        if (!(config instanceof GitHubAppConfig installation) || installation.installationId() == null)
            return List.of();
        String id = installation.installationId().toString();
        Long app = installation.appId();
        // A row that another installation is bound to does not prove which App installed this one.
        boolean boundElsewhere = instanceKey != null && !instanceKey.equals(id);
        return List.of(installation(
                ScmOrigin.of(installation.serverUrl()).orElseThrow(),
                app == null || boundElsewhere ? ANY_APP : app.toString(),
                id));
    }

    @Override
    public List<Resource> lessExact(Resource resource) {
        return resource.type() == ResourceType.INSTALLATION && !ANY_APP.equals(resource.parentId())
                ? List.of(installation(resource.origin(), ANY_APP, resource.resourceId()))
                : List.of();
    }

    @Override
    public boolean overlaps(Resource owned, Resource target) {
        return owned.type() == ResourceType.INSTALLATION
                && target.type() == ResourceType.INSTALLATION
                && owned.origin().equals(target.origin())
                && owned.resourceId().equals(target.resourceId())
                && (ANY_APP.equals(owned.parentId()) || ANY_APP.equals(target.parentId()));
    }

    /** The App removes its installation with its own key, so no stored credential does. */
    @Override
    public Optional<CredentialBundle> removalCredential(
            Resource target, ConnectionConfig config, Supplier<Optional<CredentialBundle>> stored) {
        return Optional.empty();
    }

    private static Resource installation(String origin, String app, String id) {
        return new Resource(IntegrationKind.GITHUB, origin, ResourceType.INSTALLATION, app, id, null);
    }
}
