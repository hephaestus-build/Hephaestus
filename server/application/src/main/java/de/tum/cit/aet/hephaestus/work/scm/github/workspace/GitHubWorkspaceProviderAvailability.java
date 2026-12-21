package de.tum.cit.aet.hephaestus.work.scm.github.workspace;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.work.scm.github.GitHubProperties;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceProviderAvailability;
import java.util.Optional;
import org.springframework.stereotype.Component;

/**
 * Exposes the GitHub-App installation URL to the workspace creation wizard.
 *
 * <p>Offer installation only if the App can also sync it and verify the account that authorized it.
 */
@Component
public class GitHubWorkspaceProviderAvailability implements WorkspaceProviderAvailability {

    private final GitHubProperties gitHubProperties;

    public GitHubWorkspaceProviderAvailability(GitHubProperties gitHubProperties) {
        this.gitHubProperties = gitHubProperties;
    }

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.GITHUB;
    }

    @Override
    public Optional<String> hintUrl() {
        var app = gitHubProperties.app();
        if (app.id() > 0 && app.hasSigningKey() && app.hasUserAuthorization()) {
            return Optional.ofNullable(app.installationUrl());
        }
        return Optional.empty();
    }
}
