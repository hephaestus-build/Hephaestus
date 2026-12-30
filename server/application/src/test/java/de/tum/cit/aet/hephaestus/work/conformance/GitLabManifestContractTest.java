package de.tum.cit.aet.hephaestus.work.conformance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.actions.egress.OutboundEgressGuard;
import de.tum.cit.aet.hephaestus.actions.integrations.gitlab.feedback.ScriptedGitLabNotes;
import de.tum.cit.aet.hephaestus.actions.scm.feedback.ScmCommentTargetResolver;
import de.tum.cit.aet.hephaestus.actions.spi.SummaryReceipt;
import de.tum.cit.aet.hephaestus.connections.integrations.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.integrations.gitlab.GitLabCalls;
import de.tum.cit.aet.hephaestus.connections.integrations.gitlab.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.connections.integrations.gitlab.webhook.GitLabSubjectParser;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.GitLabManifest;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.work.spi.IntegrationManifest;
import org.junit.jupiter.api.Test;
import org.springframework.graphql.client.HttpGraphQlClient;

class GitLabManifestContractTest extends ScmManifestContractTest {

    @Test
    void shouldNotTreatGitLabsRecordedAssociationAsTheOriginallyApprovedCommit() {
        var head = "a".repeat(40);
        assertThat(new GitLabManifest().reviewCommitFor(head, head)).isEqualTo("UNKNOWN");
        assertThat(new GitLabManifest().reviewCommitFor("b".repeat(40), head)).isEqualTo("UNKNOWN");
    }

    @Override
    public IntegrationManifest manifest() {
        return new GitLabManifest();
    }

    @Override
    public Webhook webhook() {
        return new Webhook(
                new GitLabSubjectParser(), "gitlab.?connection.11.issue", "issue", ScmItemEvents.ISSUE_OPENED);
    }

    @Override
    ConnectionConfig config() {
        return new GitLabConfig(origin(), 42L, null);
    }

    @Override
    String origin() {
        return "https://gitlab.example";
    }

    @Override
    Summary summary(ScmCommentTargetResolver targets, HttpGraphQlClient client) {
        var gitlab = mock(GitLabCalls.class);
        var graphQl = mock(GitLabCalls.Access.class);
        when(gitlab.ofWorkspace(WORKSPACE, 11L)).thenReturn(graphQl);
        when(graphQl.graphQl(any(), any())).thenReturn(client);
        return new Summary(
                ScriptedGitLabNotes.summaryWriter(gitlab, mock(OutboundEgressGuard.class), targets),
                new SummaryReceipt("gid://gitlab/Note/789", null));
    }
}
