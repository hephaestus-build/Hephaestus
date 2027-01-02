package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests;
import de.tum.cit.aet.hephaestus.context.entities.items.integrations.scm.RepositoryWorkContract;
import de.tum.cit.aet.hephaestus.context.evidence.pin.InMemoryEvidenceObjects;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.GitHubRequests;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.GitHubWorkRequests;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import org.springframework.context.annotation.Import;

@Import(InMemoryEvidenceObjects.class)
class GitHubWorkApiIntegrationTest extends RepositoryWorkContract {
    @Override
    protected IntegrationKind kind() {
        return IntegrationKind.GITHUB;
    }

    @Override
    protected IdentityProvider provider() {
        return ensureGitHubProvider();
    }

    @Override
    protected List<Type> types() {
        return List.of(
                new Type("github.pull_request", "/work/github/pull-requests", true),
                new Type("github.issue", "/work/github/issues", true));
    }

    @Override
    protected Noun noun() {
        return new Noun("/work/github/repositories", "repository", "repositoryId");
    }

    @Override
    protected Set<String> missing() {
        return Set.of();
    }

    @Override
    protected Set<Requests.Read<?, ?>> operations() {
        return new GitHubIntegration().reads();
    }

    @Override
    protected void comment(
            Requests.Transport tool, StoredWorkFixtures.Work issue, long author, String words, Instant at) {
        var ref = new GitHubWorkRequests.Ref("b".repeat(40));
        when(tool.read(eq(GitHubWorkRequests.REVISION), any()))
                .thenReturn(new GitHubWorkRequests.Revision("issue-node", "open", at, ref, false, false, false));
        when(tool.read(eq(GitHubRequests.MESSAGES), any()))
                .thenReturn(List.of(
                        new GitHubRequests.Message(5, new GitHubRequests.Author(author), words, null, null, at, null)));
    }
}
