package de.tum.cit.aet.hephaestus.context.integrations.gitlab.declaration;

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
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.GitLabTestReports;
import de.tum.cit.aet.hephaestus.testconfig.StoredBranches;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.springframework.context.annotation.Import;

@Import({InMemoryEvidenceObjects.class, StoredBranches.class})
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
                new Type("gitlab.work_item", "/work/gitlab/issues", true));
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

    @Override
    protected void discuss(
            Requests.Transport tool,
            StoredWorkFixtures.Work change,
            long author,
            String file,
            String head,
            Instant at) {
        var place = change.place();
        var subject = new GitLabWorkRequests.Subject(place.nativeId(), change.number(), true);
        when(tool.read(GitLabWorkRequests.REVISION, subject))
                .thenReturn(new GitLabWorkRequests.Revision(
                        change.nativeId(),
                        place.nativeId(),
                        change.number(),
                        "opened",
                        head,
                        false,
                        false,
                        false,
                        at,
                        null,
                        null));
        var note = new GitLabNotes.Note(
                7,
                new GitLabNotes.Author(author, false),
                "Say why once is enough.",
                false,
                false,
                change.nativeId(),
                at,
                true,
                false,
                null,
                new GitLabNotes.Place(head, file, file, null, 1, null));
        when(tool.read(GitLabNotes.DISCUSSIONS, subject))
                .thenReturn(List.of(new GitLabNotes.Discussion("d".repeat(40), List.of(note))));

        String project = "gid://gitlab/Project/" + place.nativeId();
        String mergeRequest = "gid://gitlab/MergeRequest/" + change.nativeId();
        var visible = GitLabTestReports.answer(Map.of("project.id", project, "project.publicJobs", true));
        when(tool.read(GitLabWorkRequests.JOB_VISIBILITY, place.path())).thenReturn(visible);
        var all = new GitLabWorkRequests.Report(place.path(), change.number(), Optional.empty(), Optional.empty());
        var job = new GitLabWorkRequests.Report(place.path(), change.number(), Optional.of("88"), Optional.empty());
        var summary =
                GitLabTestReports.report(project, mergeRequest, head, GitLabTestReports.summary(1, Optional.empty()));
        var failed = GitLabTestReports.report(
                project, mergeRequest, head, GitLabTestReports.cases(job.jobId(), Optional.empty()));
        when(tool.read(GitLabWorkRequests.TESTS, all)).thenReturn(summary);
        when(tool.read(GitLabWorkRequests.TESTS, job)).thenReturn(failed);
    }
}
