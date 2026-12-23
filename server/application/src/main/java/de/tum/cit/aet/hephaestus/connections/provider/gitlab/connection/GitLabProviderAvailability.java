package de.tum.cit.aet.hephaestus.connections.provider.gitlab.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.GitLabInstance;
import de.tum.cit.aet.hephaestus.platform.security.ScmOrigin;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceProviderAvailability;
import java.util.Optional;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** Exposes the GitLab default server URL to the workspace creation wizard when GitLab is enabled. */
@Component
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true")
public class GitLabProviderAvailability implements WorkspaceProviderAvailability {

    private final GitLabInstance gitLab;

    public GitLabProviderAvailability(GitLabInstance gitLab) {
        this.gitLab = gitLab;
    }

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.GITLAB;
    }

    @Override
    public Optional<String> hintUrl() {
        return Optional.of(gitLab.defaultServerUrl());
    }

    /** The origin, so that the page can compare it with the address of a login provider. */
    @Override
    public Optional<String> setupUrl() {
        return hintUrl().map(url -> ScmOrigin.of(url).orElse(url));
    }
}
