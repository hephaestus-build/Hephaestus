package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests;
import de.tum.cit.aet.hephaestus.context.entities.items.integrations.scm.RepositoryWorkContract;
import de.tum.cit.aet.hephaestus.context.evidence.pin.InMemoryEvidenceObjects;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.GitLabNotes;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.GitLabWorkRequests;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import org.springframework.context.annotation.Import;

@Import(InMemoryEvidenceObjects.class)
class GitLabWorkApiIntegrationTest extends RepositoryWorkContract {
    @Override
    protected IntegrationKind kind() {
        return IntegrationKind.GITLAB;
    }

    @Override
    protected IdentityProvider provider() {
        return ensureGitLabProvider();
    }

    @Override
    protected List<Type> types() {
        return List.of(
                new Type("gitlab.merge_request", "/work/gitlab/merge-requests", true),
                new Type("gitlab.issue", "/work/gitlab/issues", true));
    }

    @Override
    protected Noun noun() {
        return new Noun("/work/gitlab/projects", "project", "projectId");
    }

    @Override
    protected Set<String> missing() {
        return Set.of();
    }

    @Override
    protected Set<Requests.Read<?, ?>> operations() {
        return new GitLabIntegration().reads();
    }

    @Override
    protected void comment(
            Requests.Transport tool, StoredWorkFixtures.Work issue, long author, String words, Instant at) {
        long project = issue.place().nativeId();
        when(tool.read(eq(GitLabWorkRequests.REVISION), any()))
                .thenReturn(new GitLabWorkRequests.Revision(
                        issue.nativeId(),
                        project,
                        issue.number(),
                        "opened",
                        null,
                        false,
                        false,
                        false,
                        at,
                        null,
                        null));
        var note = new GitLabNotes.Note(
                5, new GitLabNotes.Author(author, false), words, false, false, issue.nativeId(), at);
        when(tool.read(eq(GitLabNotes.DISCUSSIONS), any()))
                .thenReturn(List.of(new GitLabNotes.Discussion("c".repeat(40), List.of(note))));
    }
}
