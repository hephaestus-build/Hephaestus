package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ProviderUser;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ToolWorkHistory;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ToolWorkRows;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.pullrequest.HeadPipelineDetails;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.evidence.pin.ArtifactRecords;
import de.tum.cit.aet.hephaestus.context.evidence.pin.ChangeCopies;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.discussion.Discussion;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.mergerequest.Approval;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.mergerequest.MergeRequest;
import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions;
import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions.Tx;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.IntStream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionOperations;

/** The page of an issue or a merge request reads GitLab's own rows. */
class GitLabWorkRowsIntegrationTest extends GitLabTablesIntegrationTest {
    @Autowired
    private GitLabWorkRows rows;

    @Test
    void keepsTheCurrentChangeAndTheOneWithTheThread(@Autowired ArtifactRecords records) {
        var change = mergeRequest(7, true);
        note(change, discussion(change), reviewer, "Discuss the original change.");
        jdbc.update("UPDATE gitlab.merge_request SET head_sha=? WHERE id=?", "c".repeat(40), change.getId());
        new ChangeCopies(records, item(new ItemKind(ItemKind.GITLAB_MERGE_REQUEST), change)).verifyRelease();
    }

    @Test
    void shouldShowAMergeRequestAndCountItsFilesOnlyAfterItWasReadWhole() {
        var change = mergeRequest(7, true);
        jdbc.update(
                "UPDATE gitlab.merge_request SET additions = 0, deletions = 0, changed_files = 0, commits = 0,"
                        + " head_pipeline_sha = head_sha, head_pipeline_status = 'failed', detailed_merge_status = 'conflict'"
                        + " WHERE id = ?",
                change.getId());

        item(ScmItemEvents.MERGE_REQUEST, change);
        var unread = rows.work(workspaceId, ScmItemEvents.MERGE_REQUEST, change.getId())
                .orElseThrow();
        jdbc.update("UPDATE gitlab.merge_request SET read_whole_at = now() WHERE id = ?", change.getId());
        var read = rows.work(workspaceId, ScmItemEvents.MERGE_REQUEST, change.getId())
                .orElseThrow();

        assertThat(unread.changedFiles()).isNull();
        assertThat(read.changedFiles()).isZero();
        assertThat(read)
                .extracting(
                        ToolWorkRows.Work::path,
                        ToolWorkRows.Work::state,
                        ToolWorkRows.Work::head,
                        ToolWorkRows.Work::base,
                        ToolWorkRows.Work::mergeStatus)
                .containsExactly(project.getPathWithNamespace(), "OPEN", "topic", "main", "conflict");
        assertThat(read.currentChecks()).hasToString("FAILURE");
        assertThat(rows.work(workspaceId, ScmItemEvents.WORK_ITEM, change.getId()))
                .isEmpty();
    }

    @Test
    void shouldShowAPipelineWithItsOwnCommitWhenASyncReplacesItDuringTheRead(
            @Autowired MeetingTransactions meetings, @Autowired TransactionOperations transactions) {
        var change = mergeRequest(7, true);
        long id = change.getId();
        Function<HeadPipelineDetails, Boolean> sync = pipeline -> transactions.execute(status -> {
            var row = mergeRequests.findById(id).orElseThrow();
            row.observeHeadPipeline(pipeline.sha(), "failed", Instant.parse("2026-12-01T10:00:00Z"));
            return row.setHeadPipeline(pipeline);
        });
        assertThat(sync.apply(pipeline("a", 1, "first"))).isTrue();
        assertThat(mergeRequests.findHeadPipeline(workspaceId, id)).isEmpty();
        item(ScmItemEvents.MERGE_REQUEST, change);
        assertThat(mergeRequests.findHeadPipeline(workspaceId + 1, id)).isEmpty();
        var next = pipeline("b", 2, "second", "third");

        var met = meetings.meet(
                Tx.stopping(
                        () -> rows.work(workspaceId, ScmItemEvents.MERGE_REQUEST, id), "from gitlab.merge_request "),
                Tx.running(() -> sync.apply(next)));

        var shown = met.first().orElseThrow();
        assertThat(shown.checked()).isEqualTo(next.sha());
        assertThat(shown.pipeline()).isEqualTo(next);
    }

    /** As many jobs as names, and one test suite, so the two lists differ in their length. */
    private static HeadPipelineDetails pipeline(String commit, int tests, String... jobs) {
        String path = "/o/r/-/pipelines/" + tests;
        var counts = new HeadPipelineDetails.Counts(tests, tests, 0, 0, 0);
        return new HeadPipelineDetails(
                commit.repeat(40),
                path,
                IntStream.range(0, jobs.length)
                        .mapToObj(place -> new HeadPipelineDetails.Job(
                                tests * 10L + place,
                                jobs[place],
                                null,
                                "FAILED",
                                null,
                                null,
                                HeadPipelineDetails.Job.path(path, tests * 10L + place)))
                        .toList(),
                true,
                new HeadPipelineDetails.Report(
                        counts, false, List.of(new HeadPipelineDetails.Suite("suite of " + commit, counts))));
    }

    @Test
    void shouldShowNoWorkThatIsConfidentialDeletedOrOfAnErasedPerson() {
        var confidential = issue(1, 0);
        jdbc.update("UPDATE gitlab.issue SET confidential = TRUE WHERE id = ?", confidential.getId());
        var deleted = mergeRequest(2, true);
        jdbc.update("UPDATE gitlab.merge_request SET deleted_at = now() WHERE id = ?", deleted.getId());
        var shown = issue(3, 0);

        assertThat(rows.work(workspaceId, ScmItemEvents.WORK_ITEM, confidential.getId()))
                .isEmpty();
        assertThat(rows.work(workspaceId, ScmItemEvents.MERGE_REQUEST, deleted.getId()))
                .isEmpty();
        assertThat(rows.work(workspaceId, ScmItemEvents.WORK_ITEM, shown.getId()))
                .isPresent();

        erase(author);

        assertThat(rows.work(workspaceId, ScmItemEvents.WORK_ITEM, shown.getId()))
                .isEmpty();
        assertThat(rows.people(ScmItemEvents.WORK_ITEM, shown.getId())).isEmpty();
    }

    @Test
    void shouldNameEachReviewerOnceWithWhereTheirReviewStands() {
        var change = mergeRequest(7, true);
        var asked = person();
        var approver = person();
        var refuses = person();
        var erased = person();
        reviewer(change, asked, null);
        reviewer(change, refuses, "REQUESTED_CHANGES");
        reviewer(change, erased, "APPROVED");
        approve(change, approver);
        note(change, discussion(change), approver, "One more thing.");
        // A note on a line is a comment, so its author is no reviewer.
        note(change, discussion(change), reviewer, "This name says nothing.");
        note(change, discussion(change), author, "A note to myself.");
        erase(erased);

        assertThat(rows.reviewers(List.of(change.getId())).get(change.getId()))
                .extracting(found -> found.account().id(), ToolWorkRows.Reviewer::standing)
                .containsExactlyInAnyOrder(
                        tuple(asked.getId(), ToolWorkRows.Standing.REQUESTED),
                        tuple(approver.getId(), ToolWorkRows.Standing.APPROVED),
                        tuple(refuses.getId(), ToolWorkRows.Standing.CHANGES_REQUESTED));
        assertThat(rows.requestedTeams(change.getId(), List.of(1L))).isEmpty();
    }

    @Test
    void shouldTellWhatHappenedWithoutTheWordsOfAnErasedPerson() {
        var change = mergeRequest(7, true);
        var erased = person();
        var theirs = discussion(change);
        note(change, null, reviewer, "Please look at the names.");
        note(change, theirs, reviewer, "This name says nothing.");
        note(change, null, erased, "Words of an erased person.");
        approve(change, reviewer);
        jdbc.update("UPDATE gitlab.approval SET withdrawn_at = now() WHERE merge_request_id = ?", change.getId());
        jdbc.update("""
                INSERT INTO gitlab.reviewer (merge_request_id, user_id, state, state_changed_at)
                VALUES (?, ?, 'REQUESTED_CHANGES', now())
                """, change.getId(), person().getId());
        erase(erased);

        var history = rows.happened().history(ScmItemEvents.MERGE_REQUEST, change.getId(), 0, 50);

        assertThat(history)
                .extracting(ToolWorkHistory.Event::kind, ToolWorkHistory.Event::body, ToolWorkHistory.Event::decision)
                .containsExactlyInAnyOrder(
                        tuple("PULL_REQUEST_OPENED", null, null),
                        tuple("COMMENTED", "Please look at the names.", null),
                        tuple("CODE_COMMENTED", "This name says nothing.", null),
                        tuple("REVIEW_APPROVED", null, null),
                        tuple("REVIEW_CHANGES_REQUESTED", null, "CHANGES_REQUESTED"));
        assertThat(history)
                .filteredOn(event -> event.kind().equals("CODE_COMMENTED"))
                .extracting(ToolWorkHistory.Event::threadId)
                .containsExactly(theirs.getNativeId());
        assertThat(rows.happened().history(ScmItemEvents.MERGE_REQUEST, change.getId(), 0, 2))
                .isEqualTo(history.subList(0, 2));
        assertThat(rows.happened().history(ScmItemEvents.MERGE_REQUEST, change.getId(), 2, 50))
                .isEqualTo(history.subList(2, history.size()));
    }

    @Test
    void shouldShowTheCommentsOnLinesLatestFirstWithTheirDiscussion() {
        var change = mergeRequest(7, true);
        Discussion theirs = discussion(change);
        note(change, theirs, reviewer, "Why not reuse the reader?");
        note(change, theirs, author, "I shall.");
        note(change, null, reviewer, "Not on a line.");
        jdbc.update(
                "UPDATE gitlab.note SET created_at = created_at - interval '1 hour' WHERE discussion_id = ? AND author_id = ?",
                theirs.getId(),
                reviewer.getId());

        var replies = rows.happened().replies(change.getId(), 50);

        assertThat(replies)
                .extracting(ToolWorkHistory.Reply::body, ToolWorkHistory.Reply::root, ToolWorkHistory.Reply::threadId)
                .containsExactly(
                        tuple("I shall.", false, theirs.getNativeId()),
                        tuple("Why not reuse the reader?", true, theirs.getNativeId()));
        assertThat(replies.getFirst())
                .extracting(ToolWorkHistory.Reply::path, ToolWorkHistory.Reply::side, ToolWorkHistory.Reply::line)
                .containsExactly("Files.java", "RIGHT", 3);
        assertThat(replies.getFirst().outdated()).isFalse();
    }

    private ProviderUser person() {
        return users.saveAndFlush(TestUserFactory.createUser(
                nativeId(),
                "person-" + UUID.randomUUID(),
                providers.findById(serverId).orElseThrow()));
    }

    private void approve(MergeRequest change, ProviderUser person) {
        var approval = new Approval();
        approval.setMergeRequest(change);
        approval.setUser(person);
        approval.setApprovedAt(Instant.now());
        approvals.saveAndFlush(approval);
    }

    private void reviewer(MergeRequest change, ProviderUser person, @Nullable String state) {
        jdbc.update(
                "INSERT INTO gitlab.reviewer (merge_request_id, user_id, state) VALUES (?, ?, ?)",
                change.getId(),
                person.getId(),
                state);
    }

    private void erase(ProviderUser person) {
        jdbc.update(
                "INSERT INTO identity_restriction (id, kind, server_id, provider_user_key, provider_team_id)"
                        + " VALUES (gen_random_uuid(), 'ERASED', ?, ?, '')",
                serverId,
                Long.toString(person.getNativeId()));
    }
}
