package de.tum.cit.aet.hephaestus.work.scm.gitlab.pullrequest;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.evidence.CitationSide;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.ScmDiffVersion;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.pullrequest.GitLabMergeRequestFacts.Author;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.pullrequest.GitLabMergeRequestFacts.Decision;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.pullrequest.GitLabMergeRequestFacts.Job;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.pullrequest.GitLabMergeRequestFacts.Note;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.pullrequest.GitLabMergeRequestFacts.PipelineRef;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.pullrequest.GitLabMergeRequestFacts.Position;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.pullrequest.GitLabMergeRequestHead.Pipeline;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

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
}
