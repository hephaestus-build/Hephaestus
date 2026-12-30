package de.tum.cit.aet.hephaestus.work.conformance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.actions.egress.OutboundEgressGuard;
import de.tum.cit.aet.hephaestus.actions.integrations.github.feedback.GitHubCorrectionTestFixture;
import de.tum.cit.aet.hephaestus.actions.scm.feedback.ScmCommentTargetResolver;
import de.tum.cit.aet.hephaestus.actions.spi.SummaryReceipt;
import de.tum.cit.aet.hephaestus.connections.integrations.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.integrations.github.GitHubCalls;
import de.tum.cit.aet.hephaestus.connections.integrations.github.connection.GitHubPatConfig;
import de.tum.cit.aet.hephaestus.connections.integrations.github.webhook.GitHubSubjectParser;
import de.tum.cit.aet.hephaestus.work.integrations.github.GitHubManifest;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.work.spi.IntegrationManifest;
import org.junit.jupiter.api.Test;
import org.springframework.graphql.client.HttpGraphQlClient;

class GitHubManifestContractTest extends ScmManifestContractTest {

    @Test
    void shouldInterpretGitHubsNativeReviewCommitWithoutInventingAMissingOne() {
        var github = new GitHubManifest();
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
        return new GitHubPatConfig(null);
    }

    @Override
    String origin() {
        return "https://github.com";
    }

    @Override
    Summary summary(ScmCommentTargetResolver targets, HttpGraphQlClient client) {
        var gitHub = mock(GitHubCalls.class);
        var access = mock(GitHubCalls.Access.class);
        when(gitHub.ofWorkspace(WORKSPACE, 11L)).thenReturn(access);
        when(access.graphQl(any(), any())).thenReturn(client);
        return new Summary(
                GitHubCorrectionTestFixture.summaryWriter(gitHub, mock(OutboundEgressGuard.class), targets),
                new SummaryReceipt("PRR_prior", null));
    }
}
