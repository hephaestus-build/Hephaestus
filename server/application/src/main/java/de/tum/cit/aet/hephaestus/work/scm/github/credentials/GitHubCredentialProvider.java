package de.tum.cit.aet.hephaestus.work.scm.github.credentials;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.ApiCredentialProvider;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationRef;
import de.tum.cit.aet.hephaestus.connections.api.SourceCredentials;
import de.tum.cit.aet.hephaestus.work.scm.github.app.GitHubAppTokenService;
import java.util.Optional;
import org.springframework.stereotype.Component;

/** Returns the stored PAT or the installation identity used to mint a short-lived token. */
@Component
public class GitHubCredentialProvider implements ApiCredentialProvider {
    private final SourceCredentials credentials;
    private final GitHubAppTokenService appTokenService;

    public GitHubCredentialProvider(SourceCredentials credentials, GitHubAppTokenService appTokenService) {
        this.credentials = credentials;
        this.appTokenService = appTokenService;
    }

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.GITHUB;
    }

    @Override
    public Optional<CredentialBundle> resolve(IntegrationRef ref) {
        if (ref == null || ref.kind() != IntegrationKind.GITHUB) {
            return Optional.empty();
        }
        return credentials.gitHubCredential(ref.workspaceId(), appTokenService.getConfiguredAppId());
    }
}
