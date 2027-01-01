package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemService;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredReview;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredWorkReader;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.DiscussionEntries.Entry;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.DiscussionEntries.Kind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemSnapshot;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabWork;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.issue.GitLabIssue;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.mergerequest.Approval;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.mergerequest.MergeRequest;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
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

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldRefusePinningAfterTheWorkspaceStoppedTheProject(boolean change) {
        var item = change
                ? item(ScmItemEvents.MERGE_REQUEST, mergeRequest(7, true))
                : item(ScmItemEvents.WORK_ITEM, issue(9, 0));
        var pinned = sources.pin(item, null);

        jdbc.update("DELETE FROM gitlab.connected_project WHERE workspace_id = ?", workspaceId);

        assertRefused(pinned, ItemCaptureCode.ITEM_NOT_VISIBLE);
    }

    @Test
    void shouldRefusePinningOfAnIssueThatBecameConfidential() {
        var issue = issue(9, 0);
        var change = mergeRequest(7, true);
        closes(change, issue);
        var pinned = sources.pin(item(ScmItemEvents.WORK_ITEM, issue), null);

        jdbc.update("UPDATE gitlab.issue SET confidential = ? WHERE id = ?", true, issue.getId());

        assertRefused(pinned, ItemCaptureCode.ITEM_REMOVED);
        assertThat(stored.closedBy(StoredWorkFixtures.selected(workspaceId, change.getId())))
                .isEmpty();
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

        assertThat(stored.closedBy(StoredWorkFixtures.selected(workspaceId, change.getId())))
                .as("also of another project, in the order of the projects")
                .extracting(found -> found.work().id())
                .containsExactly(closed.getId(), elsewhere.getId());
        assertThat(stored.issues(named, List.of(7, 10)))
                .extracting(found -> found.work().id())
                .containsExactlyInAnyOrder(closed.getId(), other.getId());
        assertThat(stored.changesNumbered(named, List.of(7, 10))).isEmpty();
    }

    @Test
    void shouldShowOnlyTheApprovalAsADecisionOnTheMergeRequest() {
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
                .containsExactly(tuple(approval.getId(), StoredReview.State.APPROVED));
        assertThat(stored.review(approval.getId())).isEmpty();
        assertThat(stored.review(theirs.getId())).isEmpty();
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

        jdbc.update(
                "UPDATE gitlab.reviewer SET state = ? WHERE merge_request_id = ? AND user_id = ?",
                "REVIEWED",
                change.getId(),
                reviewer.getId());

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
        assertThatThrownBy(() -> sources.pin(pinned.item(), pinned.version())).isInstanceOf(ItemCaptureException.class);
    }

    private void assertRefused(ItemSnapshot pinned, ItemCaptureCode code) {
        assertThatThrownBy(() -> sources.pin(pinned.item(), pinned.version()))
                .isInstanceOfSatisfying(
                        ItemCaptureException.class,
                        failure -> assertThat(failure.code()).isEqualTo(code));
    }

    private void closes(MergeRequest change, GitLabIssue issue) {
        StoredWorkFixtures.closes(workspaceId, change.getId(), issue.getId());
    }
}
