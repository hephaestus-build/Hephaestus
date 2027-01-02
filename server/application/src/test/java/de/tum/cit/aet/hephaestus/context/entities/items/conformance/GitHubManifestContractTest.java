package de.tum.cit.aet.hephaestus.context.entities.items.conformance;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionConfig;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmManifest;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.connection.GitHubPatConfig;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.GitHubManifest;
import de.tum.cit.aet.hephaestus.context.integrations.github.sync.webhooks.ingress.GitHubSubjectParser;
import org.junit.jupiter.api.Test;

class GitHubManifestContractTest extends ScmManifestContractTest {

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
    public ScmManifest manifest() {
        return new GitHubManifest();
    }

    @Override
    public Webhook webhook() {
        return new Webhook(new GitHubSubjectParser(), "github.owner.repo.issues", "repository.issues");
    }

    @Override
    ConnectionConfig config() {
        return new GitHubPatConfig(null);
    }

    @Override
    String origin() {
        return "https://github.com";
    }
}
