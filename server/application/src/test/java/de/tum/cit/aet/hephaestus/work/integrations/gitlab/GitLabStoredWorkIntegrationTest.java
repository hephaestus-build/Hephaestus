package de.tum.cit.aet.hephaestus.work.integrations.gitlab;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import de.tum.cit.aet.hephaestus.work.evidence.SourceCompleteness;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.evidence.capture.CaptureContribution;
import de.tum.cit.aet.hephaestus.work.evidence.capture.CaptureRequest;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.GitLabWork;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.issue.GitLabIssue;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.mergerequest.Approval;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.mergerequest.MergeRequest;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.IssueContentSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.PullRequestContentSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.ReviewThreadContentSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemService;
import de.tum.cit.aet.hephaestus.work.scm.domain.stored.StoredReview;
import de.tum.cit.aet.hephaestus.work.scm.domain.stored.StoredWorkReader;
import de.tum.cit.aet.hephaestus.work.spi.DiscussionEntries.Entry;
import de.tum.cit.aet.hephaestus.work.spi.DiscussionEntries.Kind;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.work.spi.ItemSnapshot;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;

/** A review captures GitLab's work from GitLab's own tables. No row of this test is in a table of another tool. */
class GitLabStoredWorkIntegrationTest extends GitLabTablesIntegrationTest {
    @Autowired
    private ScmItemService sources;

    @Autowired
    private StoredWorkReader stored;

    @Test
    void shouldCaptureAnIssueWithItsNotesAtTheRevisionThatWasPinned() {
        var issue = issue(9, 1);
        note(issue, null, reviewer, "It fails twice.");
        var pinned = sources.pin(item(ScmItemEvents.WORK_ITEM, issue), null);
        var kinds = Set.of(IssueContentSource.CORE, IssueContentSource.COMMENTS);

        var captured = capture(pinned, kinds);

        assertThat(text(captured)).contains("Read a file twice", "The second read fails.", "It fails twice.");
        assertThat(captured.completeness()).containsEntry(IssueContentSource.COMMENTS, SourceCompleteness.COMPLETE);
        assertThat(captured.captureLimitations()).isEmpty();
        assertThat(untimed(capture(pinned, kinds))).as("a retry of the capture").isEqualTo(untimed(captured));

        jdbc.update("UPDATE gitlab.issue SET title = 'Another title' WHERE id = ?", issue.getId());
        assertRefused(pinned, kinds, ItemCaptureCode.VERSION_UNAVAILABLE);
    }

    @Test
    void shouldCaptureAMergeRequestWithTheNotesOnItsLines() {
        var change = mergeRequest(7, true);
        note(change, null, reviewer, "Please look at the names.");
        note(change, discussion(change), reviewer, "This name says nothing.");
        var pinned = sources.pin(item(ScmItemEvents.MERGE_REQUEST, change), null);
        var kinds = Set.of(
                PullRequestContentSource.CORE, PullRequestContentSource.COMMENTS, ReviewThreadContentSource.KIND);

        var captured = capture(pinned, kinds);

        assertThat(text(captured)).contains("Close files", "This name says nothing.");
        assertThat(captured.completeness())
                .containsEntry(PullRequestContentSource.COMMENTS, SourceCompleteness.COMPLETE)
                .containsEntry(ReviewThreadContentSource.KIND, SourceCompleteness.COMPLETE);
        assertThat(untimed(capture(pinned, kinds))).as("a retry of the capture").isEqualTo(untimed(captured));

        jdbc.update("UPDATE gitlab.merge_request SET head_sha = ? WHERE id = ?", "c".repeat(40), change.getId());
        assertRefused(pinned, kinds, ItemCaptureCode.VERSION_UNAVAILABLE);
    }

    @Test
    void shouldNameTheNotesOfAnIssueThatAreNotStored() {
        var issue = issue(9, 2);
        note(issue, null, reviewer, "One of two.");

        var captured =
                capture(sources.pin(item(ScmItemEvents.WORK_ITEM, issue), null), Set.of(IssueContentSource.COMMENTS));

        assertThat(captured.completeness()).containsEntry(IssueContentSource.COMMENTS, SourceCompleteness.PARTIAL);
        assertThat(captured.captureLimitations())
                .containsEntry(IssueContentSource.COMMENTS, List.of("COMMENTS_NOT_READ_WHOLE"));
    }

    @Test
    void shouldNameTheDiscussionOfAMergeRequestThatWasNotReadWhole() {
        var change = mergeRequest(7, null);

        var captured = capture(
                sources.pin(item(ScmItemEvents.MERGE_REQUEST, change), null),
                Set.of(PullRequestContentSource.COMMENTS));

        assertThat(captured.completeness())
                .containsEntry(PullRequestContentSource.COMMENTS, SourceCompleteness.PARTIAL);
        assertThat(captured.captureLimitations())
                .containsEntry(PullRequestContentSource.COMMENTS, List.of("DISCUSSION_NOT_READ_WHOLE"));
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldCaptureNothingAfterTheWorkspaceStoppedTheProject(boolean change) {
        var item = change
                ? item(ScmItemEvents.MERGE_REQUEST, mergeRequest(7, true))
                : item(ScmItemEvents.WORK_ITEM, issue(9, 0));
        var pinned = sources.pin(item, null);

        jdbc.update("DELETE FROM gitlab.connected_project WHERE workspace_id = ?", workspaceId);

        assertRefused(
                pinned,
                Set.of(change ? PullRequestContentSource.CORE : IssueContentSource.CORE),
                ItemCaptureCode.ITEM_NOT_VISIBLE);
    }

    @Test
    void shouldCaptureNothingOfAnIssueThatBecameConfidential() {
        var issue = issue(9, 0);
        var change = mergeRequest(7, true);
        closes(change, issue);
        var pinned = sources.pin(item(ScmItemEvents.WORK_ITEM, issue), null);

        jdbc.update("UPDATE gitlab.issue SET confidential = TRUE WHERE id = ?", issue.getId());

        assertRefused(pinned, Set.of(IssueContentSource.CORE), ItemCaptureCode.ITEM_REMOVED);
        assertThat(stored.closedBy(change.getId())).isEmpty();
        assertThat(stored.issues(project.getId(), List.of(9))).isEmpty();
    }

    @Test
    void shouldReadTheIssuesThatAMergeRequestClosesAndNoMergeRequestAsAnIssue() {
        // GitLab numbers issues and merge requests apart, so both can have the number 7.
        var closed = issue(7, 0);
        var other = issue(10, 0);
        var change = mergeRequest(7, true);
        long named = project.getId();
        project = projects.saveAndFlush(project("elsewhere-" + UUID.randomUUID()));
        var elsewhere = issue(7, 0);
        closes(change, elsewhere);
        closes(change, closed);

        assertThat(stored.closedBy(change.getId()))
                .as("also of another project, in the order of the projects")
                .extracting(found -> found.work().id())
                .containsExactly(closed.getId(), elsewhere.getId());
        assertThat(stored.issues(named, List.of(7, 10)))
                .extracting(found -> found.work().id())
                .containsExactlyInAnyOrder(closed.getId(), other.getId());
        assertThat(stored.changesNumbered(named, List.of(7, 10))).isEmpty();
    }

    @Test
    void shouldReadAnApprovalAndADiscussionOfAnotherPersonAsReviews() {
        var change = mergeRequest(7, true);
        var approval = new Approval();
        approval.setMergeRequest(change);
        approval.setUser(reviewer);
        approval.setApprovedAt(Instant.now());
        approval = approvals.saveAndFlush(approval);
        var theirs = discussion(change);
        note(change, theirs, reviewer, "Why not reuse the reader?");
        note(change, theirs, author, "I shall.");
        note(change, discussion(change), author, "A note to myself.");

        assertThat(stored.reviewsOf(change.getId()))
                .extracting(StoredReview::id, StoredReview::state)
                .containsExactlyInAnyOrder(
                        tuple(approval.getId(), StoredReview.State.APPROVED),
                        tuple(theirs.getId(), StoredReview.State.COMMENTED));
        assertThat(stored.review(approval.getId()))
                .hasValueSatisfying(review -> assertThat(review.state()).isEqualTo(StoredReview.State.APPROVED));
        assertThat(stored.review(theirs.getId()))
                .hasValueSatisfying(review -> assertThat(review.state()).isEqualTo(StoredReview.State.COMMENTED));
    }

    /** GitLab keeps the request on the reviewer. The review of the change must still see that somebody asked for changes. */
    @Test
    void shouldReadTheRequestOfAReviewerForChangesUntilTheyTakeItBack() {
        var change = mergeRequest(7, true);
        jdbc.update(
                "INSERT INTO gitlab.reviewer (merge_request_id, user_id, state, state_changed_at)"
                        + " VALUES (?, ?, 'REQUESTED_CHANGES', now())",
                change.getId(),
                reviewer.getId());
        var decision = Set.of(new Entry(Kind.REVIEW_DECISION, reviewer.getNativeId()));

        assertThat(stored.reviewsOf(change.getId())).singleElement().satisfies(review -> {
            assertThat(review.id()).isNull();
            assertThat(review.state()).isEqualTo(StoredReview.State.CHANGES_REQUESTED);
            assertThat(Objects.requireNonNull(review.author()).getId()).isEqualTo(reviewer.getId());
        });
        assertThat(stored.present(workspaceId, change.getId(), decision)).isEqualTo(decision);
        assertThat(text(capture(
                        sources.pin(item(ScmItemEvents.MERGE_REQUEST, change), null),
                        Set.of(ReviewThreadContentSource.KIND))))
                .contains("CHANGES_REQUESTED", reviewer.getLogin());

        jdbc.update("UPDATE gitlab.reviewer SET state = 'REVIEWED' WHERE merge_request_id = ?", change.getId());

        assertThat(stored.reviewsOf(change.getId())).isEmpty();
        assertThat(stored.present(workspaceId, change.getId(), decision)).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldAnswerNothingForWorkWithoutARowOfGitLab(boolean change) {
        GitLabWork work = change ? mergeRequest(7, true) : issue(9, 0);
        long id = work.getId();
        var pinned = sources.pin(item(change ? ScmItemEvents.MERGE_REQUEST : ScmItemEvents.WORK_ITEM, work), null);

        jdbc.update("DELETE FROM gitlab." + (change ? "merge_request" : "issue") + " WHERE id = ?", id);

        assertThat(stored.revision(id)).isEmpty();
        assertThat(stored.issue(id)).isEmpty();
        assertThat(stored.change(id)).isEmpty();
        assertThat(stored.discussion(id)).isEmpty();
        assertThat(stored.messages(id)).isEmpty();
        assertThatThrownBy(
                        () -> capture(pinned, Set.of(change ? PullRequestContentSource.CORE : IssueContentSource.CORE)))
                .isInstanceOf(ItemCaptureException.class);
    }

    private void assertRefused(ItemSnapshot pinned, Set<SourceKind> kinds, ItemCaptureCode code) {
        assertThatThrownBy(() -> capture(pinned, kinds))
                .isInstanceOfSatisfying(
                        ItemCaptureException.class,
                        failure -> assertThat(failure.code()).isEqualTo(code));
    }

    private CaptureContribution capture(ItemSnapshot pinned, Set<SourceKind> kinds) {
        return sources.capture(pinned, new CaptureRequest(UUID.randomUUID(), UUID.randomUUID(), 1, kinds, "3.5.0", 3));
    }

    /** Without the time of the capture, which is the only difference between two captures of one version. */
    private static String untimed(CaptureContribution captured) {
        var at = Pattern.compile("\"captured_at\" : \"([^\"]+)\"").matcher(text(captured));
        return at.find() ? text(captured).replace(at.group(1), "") : text(captured);
    }

    private static String text(CaptureContribution captured) {
        return captured.files().entrySet().stream()
                .sorted(Map.Entry.comparingByKey())
                .map(file -> file.getKey() + "\n" + new String(file.getValue(), StandardCharsets.UTF_8))
                .collect(Collectors.joining("\n"));
    }

    private void closes(MergeRequest change, GitLabIssue issue) {
        jdbc.update(
                "INSERT INTO gitlab.merge_request_closing_issue (merge_request_id, issue_id) VALUES (?, ?)",
                change.getId(),
                issue.getId());
    }
}
