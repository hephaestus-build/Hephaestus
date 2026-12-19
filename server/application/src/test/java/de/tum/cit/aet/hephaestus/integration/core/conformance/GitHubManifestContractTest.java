package de.tum.cit.aet.hephaestus.integration.core.conformance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.connections.integration.core.connection.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.integration.core.spi.ApiCredentialProvider.BearerToken;
import de.tum.cit.aet.hephaestus.connections.integration.core.spi.ApiCredentialProvider.InstallationCredential;
import de.tum.cit.aet.hephaestus.connections.integration.core.spi.TokenRefresher;
import de.tum.cit.aet.hephaestus.delivery.integration.core.spi.SummaryHandle;
import de.tum.cit.aet.hephaestus.integration.core.egress.OutboundEgressGuard;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationManifest;
import de.tum.cit.aet.hephaestus.integration.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.integration.scm.feedback.ScmFeedbackFixtures;
import de.tum.cit.aet.hephaestus.integration.scm.feedback.ScmFeedbackTargetResolver;
import de.tum.cit.aet.hephaestus.integration.scm.github.app.GitHubAppTokenService;
import de.tum.cit.aet.hephaestus.integration.scm.github.common.GitHubGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.integration.scm.github.credentials.GitHubTokenRefresher;
import de.tum.cit.aet.hephaestus.integration.scm.github.feedback.GitHubSummaryWriter;
import de.tum.cit.aet.hephaestus.integration.scm.github.manifest.GitHubManifest;
import de.tum.cit.aet.hephaestus.integration.scm.github.webhook.GitHubSubjectParser;
import java.time.Instant;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.graphql.client.HttpGraphQlClient;

class GitHubManifestContractTest extends ScmManifestContractTest implements TokenRefreshContract {

    @Override
    public Mint supportedCredential() {
        var tokens = mock(GitHubAppTokenService.class);
        var expiry = Instant.parse("2035-02-01T10:20:30Z");
        when(tokens.getInstallationTokenDetails(42L))
                .thenReturn(new GitHubAppTokenService.InstallationToken("minted", expiry));
        return new Mint(
                new GitHubTokenRefresher(tokens),
                new InstallationCredential(42L, "app"),
                new BearerToken("minted", expiry));
    }

    @Override
    public TokenRefresher refresher() {
        return new GitHubTokenRefresher(null);
    }

    @Override
    public BearerToken unsupportedSource() {
        return new BearerToken("synthetic", null);
    }

    @Test
    void shouldInterpretGitHubsNativeReviewCommitWithoutInventingAMissingOne() {
        var github = manifest();
        var head = "a".repeat(40);
        assertThat(github.reviewCommitFor(head, head)).isEqualTo("CURRENT_HEAD");
        assertThat(github.reviewCommitFor("b".repeat(40), head)).isEqualTo("OTHER_COMMIT");
        assertThat(github.reviewCommitFor(null, head)).isEqualTo("UNKNOWN");
        assertThat(github.reviewCommitFor(head, null)).isEqualTo("UNKNOWN");
        assertThat(github.reviewCommitFor("", head)).isEqualTo("UNKNOWN");
    }

    @Override
    public IntegrationManifest manifest() {
        return new GitHubManifest();
    }

    @Override
    public Webhook webhook() {
        return new Webhook(
                new GitHubSubjectParser(), "github.owner.repo.issues", "repository.issues", ScmItemEvents.ISSUE_OPENED);
    }

    @Override
    ConnectionConfig config() {
        return new ConnectionConfig.GitHubPatConfig("owner", null, Set.of());
    }

    @Override
    String origin() {
        return "https://github.com";
    }

    @Override
    Summary summary(ScmFeedbackTargetResolver targets, HttpGraphQlClient client) {
        var provider = mock(GitHubGraphQlClientProvider.class);
        when(provider.forScope(WORKSPACE)).thenReturn(client);
        return new Summary(
                new GitHubSummaryWriter(
                        provider, mock(OutboundEgressGuard.class), targets, ScmFeedbackFixtures.formatter()),
                new SummaryHandle("PRR_prior", null));
    }
}
