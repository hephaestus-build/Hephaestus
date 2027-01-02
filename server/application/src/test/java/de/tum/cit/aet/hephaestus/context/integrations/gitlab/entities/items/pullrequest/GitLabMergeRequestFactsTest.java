package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.pullrequest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.context.entities.items.evidence.CitationSide;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.capture.ScmDiffVersion;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmVersion;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.client.GitLabCallsFixture;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.pullrequest.GitLabMergeRequestFacts.Author;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.pullrequest.GitLabMergeRequestFacts.Decision;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.pullrequest.GitLabMergeRequestFacts.Job;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.pullrequest.GitLabMergeRequestFacts.Note;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.pullrequest.GitLabMergeRequestFacts.PipelineRef;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.pullrequest.GitLabMergeRequestFacts.Position;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.pullrequest.GitLabMergeRequestHead.Pipeline;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.GitLabProjectAdmission;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.reactive.function.client.ClientResponse;
import reactor.core.publisher.Mono;

class GitLabMergeRequestFactsTest extends BaseUnitTest {
    private static final String BASE = "a".repeat(40);
    private static final String START = "b".repeat(40);
    private static final String HEAD = "c".repeat(40);
    private static final Instant AT = Instant.parse("2026-04-15T10:26:12Z");

    @Test
    void sameNameRetriesKeepTheirNativeIdsAndCannotCrossPipelines() {
        var run = new Pipeline(31, 42, HEAD, "manual", "feature", AT);
        var parent = new PipelineRef(31, 42, HEAD);
        var first = new Job(7, "verify", "test", "failed", null, AT, parent);
        var retry = new Job(9, "verify", "test", "manual", null, null, parent);
        assertThat(GitLabMergeRequestFacts.checkedJobs(run, List.of(first, retry))
                        .orElseThrow())
                .containsExactly(first, retry);
        assertThat(GitLabMergeRequestFacts.checkedJobs(run, List.of(first, first)))
                .isEmpty();
        for (var peer :
                List.of(new PipelineRef(32, 42, HEAD), new PipelineRef(31, 43, HEAD), new PipelineRef(31, 42, BASE))) {
            var foreign = new Job(9, "verify", "test", "success", null, AT, peer);
            assertThat(GitLabMergeRequestFacts.checkedJobs(run, List.of(first, foreign)))
                    .isEmpty();
        }
        var mr = new GitLabMergeRequestHead(99, 18, 42, HEAD, run, null, null);
        assertThat(mr.pipelineFor(HEAD)).contains(run);
        assertThat(mr.pipelineFor(BASE)).isEmpty();
    }

    @Test
    void changedStartOrBaseInvalidatesPlacementEvenWithTheSameHead() {
        var position = new Position(BASE, START, HEAD, "old.java", "new.java", null, 17, "text", null);
        var version = new ScmDiffVersion(11, BASE, START, HEAD);
        assertThat(position.on(version))
                .contains(new GitLabMergeRequestFacts.Placement(version, "new.java", 17, CitationSide.NEW));
        assertThat(position.on(new ScmDiffVersion(12, BASE, BASE, HEAD))).isEmpty();
        assertThat(position.on(new ScmDiffVersion(12, START, START, HEAD))).isEmpty();
        assertThat(new Position(BASE, START, HEAD, "old.java", "new.java", 17, 17, "text", null).on(version))
                .isEmpty();
    }

    @Test
    void withdrawalIsADatedSystemNoteAndUserTextCannotImpersonateIt() {
        var author = new Author(42);
        String body = "unapproved this merge request";
        var note = new Note(1, true, author, body, AT, 99, "MergeRequest", null, null, null);
        assertThat(note.decision(99))
                .contains(new GitLabMergeRequestFacts.DecisionNote(1, 42, Decision.WITHDRAWAL_NOTE, AT));
        assertThat(note.decision(98)).isEmpty();
        assertThat(new Note(2, false, author, body, AT, 99, "MergeRequest", null, null, null).decision(99))
                .isEmpty();
        assertThat(new Note(3, true, author, body, null, 99, "MergeRequest", null, null, null).decision(99))
                .isEmpty();
        assertThat(new Note(4, true, author, "unresolved", AT, 99, "MergeRequest", null, null, null).decision(99))
                .isEmpty();
    }

    private static final String HOST = "https://gitlab.example.test";
    private static final String MERGE = """
        {"id":99,"iid":18,"project_id":42,"sha":"%1$s",
         "diff_refs":{"base_sha":"%2$s","start_sha":"%3$s","head_sha":"%1$s"},
         "head_pipeline":{"id":31,"project_id":42,"sha":"%1$s","status":"manual"}}
        """.formatted(HEAD, BASE, START);
    private final GitLabMergeRequestFacts.Permission permission = mock(GitLabMergeRequestFacts.Permission.class);
    private final GitLabMergeRequestFacts.Request request = new GitLabMergeRequestFacts.Request(
            7,
            SourceUsePurpose.CONVERSATIONAL_MENTORING,
            new ItemRef(1, 2, ScmItemEvents.MERGE_REQUEST, 5L),
            ScmVersion.pullRequest(BASE, HEAD, "Title", null),
            new GitLabProjectAdmission.ProjectRead(
                    new GitLabProjectAdmission.ConnectionRead(
                            new ConnectionFencingToken(5, IntegrationKind.GITLAB, 0, 0), 1, 6, HOST, "group", Map.of()),
                    7,
                    42,
                    8),
            99,
            18);
    private final List<String> paths = new ArrayList<>();

    private GitLabMergeRequestFacts answers(String... responses) {
        var queue = new ArrayDeque<>(List.of(responses));
        var calls = GitLabCallsFixture.answeredBy(1, HOST, "fixture", call -> {
            paths.add(call.url().toString());
            return Mono.just(ClientResponse.create(HttpStatus.OK)
                    .header(HttpHeaders.CONTENT_TYPE, "application/json")
                    .body(queue.removeFirst())
                    .build());
        });
        when(permission.current(request)).thenReturn(true);
        return new GitLabMergeRequestFacts(calls, request, permission);
    }

    @Test
    void jobsAreBoundToTheSelectedPipelineAndARevokedGrantDiscardsTheAnswer() {
        String jobs = """
            [{"id":8,"name":"verify","stage":"test","status":"manual",
              "pipeline":{"id":31,"project_id":42,"sha":"%s"}}]
            """.formatted(HEAD);
        var facts = answers(MERGE, jobs, MERGE, MERGE, jobs);
        when(permission.pipeline(request, 31)).thenReturn(true, true, true, false);
        assertThat(facts.jobs().orElseThrow().jobs()).extracting(Job::id).containsExactly(8L);
        assertThat(facts.jobs()).isEmpty();
        assertThat(paths)
                .containsExactly(
                        HOST + "/api/v4/projects/42/merge_requests/18",
                        HOST + "/api/v4/projects/42/pipelines/31/jobs?include_retried=true&per_page=50",
                        HOST + "/api/v4/projects/42/merge_requests/18",
                        HOST + "/api/v4/projects/42/merge_requests/18",
                        HOST + "/api/v4/projects/42/pipelines/31/jobs?include_retried=true&per_page=50");
    }

    @Test
    void readsOnlyLaterPermittedRepliesBesideTheExactVersion() {
        String discussion = "d".repeat(40);
        var versions = """
            [{"id":11,"base_commit_sha":"%s","start_commit_sha":"%s","head_commit_sha":"%s"}]
            """.formatted(BASE, START, HEAD);
        var notes = """
            {"id":"%s","notes":[
            {"id":1,"system":false,"noteable_id":99,"noteable_type":"MergeRequest","author":{"id":4},
             "created_at":"2026-04-15T10:00:00Z","position":{"position_type":"text","base_sha":"%s",
             "start_sha":"%s","head_sha":"%s","new_path":"code.java","new_line":17,"line_range":null}},
            {"id":2,"system":false,"noteable_id":99,"noteable_type":"MergeRequest","author":{"id":5},
             "created_at":"2026-04-15T11:00:00Z","resolvable":true},
            {"id":3,"noteable_id":99,"noteable_type":"MergeRequest","author":{"id":5},
             "created_at":"2026-04-15T11:00:05Z"}]}
            """.formatted(discussion, BASE, START, HEAD);
        var facts = answers(MERGE, versions, notes, MERGE, versions.replace("\"id\":11", "\"id\":12"));
        when(permission.discussion(request, discussion, 1, 4)).thenReturn(true);
        when(permission.discussion(eq(request), eq(discussion), anyLong(), eq(5L)))
                .thenReturn(true);
        var reviewed = new ScmDiffVersion(11, BASE, START, HEAD);
        var result = facts.discussion(discussion, 1, reviewed, AT).orElseThrow();
        assertThat(result.laterReplies())
                .containsExactly(new GitLabMergeRequestFacts.Reply(2, 5, Instant.parse("2026-04-15T11:00:00Z"), null));
        assertThat(facts.discussion(discussion, 1, reviewed, AT)).isEmpty();
        assertThat(paths).hasSize(5);
    }
}
