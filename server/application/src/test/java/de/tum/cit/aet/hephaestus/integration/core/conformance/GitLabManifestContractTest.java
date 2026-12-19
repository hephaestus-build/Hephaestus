package de.tum.cit.aet.hephaestus.integration.core.conformance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.connections.integration.core.connection.ConnectionConfig;
import de.tum.cit.aet.hephaestus.delivery.integration.core.spi.SummaryHandle;
import de.tum.cit.aet.hephaestus.integration.core.egress.OutboundEgressGuard;
import de.tum.cit.aet.hephaestus.integration.core.spi.Capability;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationManifest;
import de.tum.cit.aet.hephaestus.integration.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.integration.scm.feedback.ScmFeedbackFixtures;
import de.tum.cit.aet.hephaestus.integration.scm.feedback.ScmFeedbackTargetResolver;
import de.tum.cit.aet.hephaestus.integration.scm.gitlab.common.GitLabGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.integration.scm.gitlab.feedback.GitLabSummaryWriter;
import de.tum.cit.aet.hephaestus.integration.scm.gitlab.manifest.GitLabManifest;
import de.tum.cit.aet.hephaestus.integration.scm.gitlab.webhook.GitLabSubjectParser;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.graphql.client.HttpGraphQlClient;

class GitLabManifestContractTest extends ScmManifestContractTest {

    @Test
    void shouldNotTreatGitLabsRecordedAssociationAsTheOriginallyApprovedCommit() {
        var head = "a".repeat(40);
        assertThat(manifest().reviewCommitFor(head, head)).isEqualTo("UNKNOWN");
        assertThat(manifest().reviewCommitFor("b".repeat(40), head)).isEqualTo("UNKNOWN");
    }

    @Test
    void shouldKeepEventDeclarationsWithoutAdvertisingWritersWhenDisabled() {
        var disabled = new GitLabManifest(false);
        assertThat(disabled.enabled()).isFalse();
        assertThat(disabled.reviewContribution().raises())
                .isEqualTo(manifest().reviewContribution().raises());
        assertThat(disabled.reviewContribution().delivers()).isEmpty();
        assertThat(disabled.declaredCapabilities())
                .doesNotContain(Capability.FEEDBACK_DELIVERY, Capability.INLINE_FEEDBACK);
    }

    @Override
    public IntegrationManifest manifest() {
        return new GitLabManifest(true);
    }

    @Override
    public Webhook webhook() {
        return new Webhook(
                new GitLabSubjectParser(), "gitlab.?connection.11.issue", "issue", ScmItemEvents.ISSUE_OPENED);
    }

    @Override
    ConnectionConfig config() {
        return new ConnectionConfig.GitLabConfig(origin(), 42L, null, Set.of(), null);
    }

    @Override
    String origin() {
        return "https://gitlab.example";
    }

    @Override
    Summary summary(ScmFeedbackTargetResolver targets, HttpGraphQlClient client) {
        var provider = mock(GitLabGraphQlClientProvider.class);
        when(provider.forScope(WORKSPACE)).thenReturn(client);
        return new Summary(
                new GitLabSummaryWriter(
                        provider, mock(OutboundEgressGuard.class), targets, ScmFeedbackFixtures.formatter()),
                new SummaryHandle("gid://gitlab/Note/789", null));
    }
}
