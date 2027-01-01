package de.tum.cit.aet.hephaestus.context.entities.items.conformance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.commands.egress.OutboundEgressGuard;
import de.tum.cit.aet.hephaestus.context.commands.scm.feedback.ScmCommentTargetResolver;
import de.tum.cit.aet.hephaestus.context.commands.spi.SummaryReceipt;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionConfig;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmManifest;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.commands.feedback.ScriptedGitLabNotes;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.GitLabCalls;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.GitLabManifest;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.sync.webhooks.ingress.GitLabSubjectParser;
import org.junit.jupiter.api.Test;
import org.springframework.graphql.client.HttpGraphQlClient;

class GitLabManifestContractTest extends ScmManifestContractTest {

    @Test
    void shouldNotTreatGitLabsRecordedAssociationAsTheOriginallyApprovedCommit() {
        var head = "a".repeat(40);
        assertThat(manifest().reviewCommitFor(head, head)).isEqualTo("UNKNOWN");
        assertThat(manifest().reviewCommitFor("b".repeat(40), head)).isEqualTo("UNKNOWN");
    }

    @Override
    public ScmManifest manifest() {
        return new GitLabManifest();
    }

    @Override
    public Webhook webhook() {
        return new Webhook(
                new GitLabSubjectParser(), "gitlab.?connection.11.issue", "issue", ScmItemEvents.WORK_ITEM_OPENED);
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
