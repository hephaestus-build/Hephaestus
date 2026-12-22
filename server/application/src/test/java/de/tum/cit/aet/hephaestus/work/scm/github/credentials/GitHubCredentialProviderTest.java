package de.tum.cit.aet.hephaestus.work.scm.github.credentials;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.ApiCredentialProvider.InstallationCredential;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationRef;
import de.tum.cit.aet.hephaestus.connections.api.SourceCredentials;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.scm.github.app.GitHubAppTokenService;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;

class GitHubCredentialProviderTest extends BaseUnitTest {

    @Mock
    private SourceCredentials credentials;

    @Mock
    private GitHubAppTokenService appTokenService;

    @Test
    void shouldUseTheConfiguredAppAndTheRequestedWorkspace() {
        var installation = new InstallationCredential(100L, "42");
        when(appTokenService.getConfiguredAppId()).thenReturn(42L);
        when(credentials.gitHubCredential(17L, 42L)).thenReturn(Optional.of(installation));

        var provider = new GitHubCredentialProvider(credentials, appTokenService);
        assertThat(provider.resolve(new IntegrationRef(IntegrationKind.GITHUB, 17L, "100")))
                .contains(installation);
    }

    @Test
    void shouldNotResolveAnotherProvider() {
        var provider = new GitHubCredentialProvider(credentials, appTokenService);
        assertThat(provider.resolve(new IntegrationRef(IntegrationKind.GITLAB, 17L, null)))
                .isEmpty();
        verifyNoInteractions(credentials, appTokenService);
    }
}
