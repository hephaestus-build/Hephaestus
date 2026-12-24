package de.tum.cit.aet.hephaestus.mentor.feedback;

import static de.tum.cit.aet.hephaestus.reviews.result.ResultTestFixtures.resultBuilder;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.mentor.adapter.DeliveredCommentLookupService;
import de.tum.cit.aet.hephaestus.mentor.feedback.delivery.PracticePageSupportReader;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackIds;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.testconfig.FeedbackTestMarkers;
import de.tum.cit.aet.hephaestus.testconfig.ReviewHistoryStartRows;
import de.tum.cit.aet.hephaestus.testconfig.Unique;
import de.tum.cit.aet.hephaestus.work.spi.DeliveredIssueCommentLookup.DeliveredComment;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.spi.FeedbackDestination;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class FeedbackBasisRepositoryIntegrationTest extends AbstractFeedbackIntegrationTest {
    @Autowired
    private FeedbackQueryRepository queries;

    @Autowired
    private PracticePageSupportReader support;

    @Autowired
    private DeliveredCommentLookupService delivered;

    @Test
    void shouldReadOnlyThisWorkspacesBasisInItsStoredOrder() {
        var parent = piece(FeedbackDestination.PRACTICE_PAGE, FeedbackState.READY, null);
        var result = result();
        bind(parent, result);
        assertThat(basis.findByWorkspaceIdAndFeedbackIdOrderByOrdinalAscIdAsc(workspace.getId(), parent.getId()))
                .extracting(FeedbackBasis::getResultId)
                .containsExactly(result.getId());
        assertThat(basis.findByWorkspaceIdAndFeedbackIdOrderByOrdinalAscIdAsc(workspace.getId() + 1, parent.getId()))
                .isEmpty();
    }

    @Test
    void shouldKeepResultsAfterFeedbackIsDeleted() {
        var parent = piece(FeedbackDestination.PRACTICE_PAGE, FeedbackState.READY, null);
        var result = result();
        bind(parent, result);
        feedback.deleteById(parent.getId());
        feedback.flush();
        assertThat(basis.findByWorkspaceIdAndFeedbackIdOrderByOrdinalAscIdAsc(workspace.getId(), parent.getId()))
                .isEmpty();
        assertThat(results.findById(result.getId())).isPresent();
    }

    @Test
    void shouldReadPinnedOriginsInOneWorkspaceForTheSelectedReviews() {
        var backfill = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO"
                        + " review(id,workspace_id,item_id,kind,item_version,origin,status,ordered_at,created_at,version_kind,audience)"
                        + " SELECT"
                        + " ?,workspace_id,item_id,kind,item_version,'BACKFILL',status,ordered_at,created_at,version_kind,audience"
                        + " FROM review WHERE workspace_id=? AND id=?",
                backfill,
                workspace.getId(),
                reviewId);
        assertThat(queries.reviewOrigins(workspace.getId(), List.of(reviewId, backfill)))
                .containsExactlyInAnyOrder(ReviewOrigin.REQUEST, ReviewOrigin.BACKFILL);
        assertThat(queries.reviewOrigins(workspace.getId() + 1, List.of(reviewId, backfill)))
                .isEmpty();
    }

    @Test
    void shouldSelectThePracticeSupportWhenMoreThanOneHundredOtherResultsAreNewer() {
        var expected = negativeResult();
        var otherPractice = result();
        for (int position = 1; position <= 100; position++) {
            currentResultOnNewWork(otherPractice, AT.plusSeconds(position));
        }
        var samePracticeMet = resultBuilder(otherPractice)
                .practiceId(expected.getPracticeId())
                .practiceVersionId(expected.getPracticeVersionId())
                .build();
        currentResultOnNewWork(samePracticeMet, AT.plusSeconds(101));
        assertThat(support.select(
                                workspace.getId(),
                                developerId,
                                expected.getPracticeId(),
                                reviewId,
                                AT.plusSeconds(102),
                                null)
                        .evidence())
                .extracting(Result::getId)
                .containsExactly(expected.getId());
        assertThatThrownBy(() -> support.select(
                        workspace.getId() + 1,
                        developerId,
                        expected.getPracticeId(),
                        reviewId,
                        AT.plusSeconds(102),
                        null))
                .isInstanceOf(NoSuchElementException.class);
    }

    /** A card of a later review rests on no result from before the start; a review that crosses it keeps its own. */
    @Test
    void shouldSupportACardWithNoResultOfAnotherReviewFromBeforeTheHistoryStart() {
        var earlier = negativeResult();
        long practice = earlier.getPracticeId();
        var later = AT.plusSeconds(1);
        // The whole instance has one start, before every review of the other tests; this review moves around it.
        var start = Instant.EPOCH.plusSeconds(1);
        ReviewHistoryStartRows.set(jdbc, start);
        reviewCreatedAt(start);
        assertThat(support.select(workspace.getId(), developerId, practice, UUID.randomUUID(), later, null)
                        .evidence())
                .as("a review created at the start")
                .extracting(Result::getId)
                .containsExactly(earlier.getId());

        reviewCreatedAt(start.minusSeconds(1));

        assertThat(support.select(workspace.getId(), developerId, practice, UUID.randomUUID(), later, null)
                        .evidence())
                .as("for a later review")
                .isEmpty();
        assertThat(support.select(workspace.getId(), developerId, practice, reviewId, later, null)
                        .evidence())
                .as("for the review itself")
                .extracting(Result::getId)
                .containsExactly(earlier.getId());
    }

    private void reviewCreatedAt(Instant at) {
        assertThat(jdbc.update("UPDATE review SET created_at = ? WHERE id = ?", Timestamp.from(at), reviewId))
                .isOne();
    }

    @Test
    void shouldUseTheSuppliedTimeForThePracticeSupportLookback() {
        var expected = negativeResult();
        assertThat(support.select(
                                workspace.getId(),
                                developerId,
                                expected.getPracticeId(),
                                reviewId,
                                AT.plus(Duration.ofDays(90)),
                                null)
                        .evidence())
                .isEmpty();
        assertThat(support.select(
                                workspace.getId(),
                                developerId,
                                expected.getPracticeId(),
                                reviewId,
                                AT.plus(Duration.ofDays(1)),
                                null)
                        .evidence())
                .extracting(Result::getId)
                .containsExactly(expected.getId());
    }

    @Test
    void shouldRequireTheRequestedWorkspacesNativeRepositoryBeforeReturningReceipts() {
        long repository = Unique.id();
        long work = Unique.id();
        var copy = deliveredReceipt(workspace.getId(), developerId, repository, work);
        var owner = persistUser("receipt-owner");
        var other = createWorkspace("receipt-monitor", "Other monitor", "receipt-monitor", AccountType.ORG, owner);
        var otherCopy = deliveredReceipt(
                other.getId(),
                Objects.requireNonNull(ensureAdminMembership(other).getAccountId()),
                repository,
                work);
        var unmonitored =
                createWorkspace("receipt-unmonitored", "Not monitored", "receipt-unmonitored", AccountType.ORG, owner);
        var kind = new ItemKind("scm.pull_request");
        assertThat(delivered
                        .findForRepository(workspace.getId(), repository, kind)
                        .get(work))
                .extracting(DeliveredComment::externalRef)
                .containsExactlyInAnyOrder(copy.getExternalRef(), otherCopy.getExternalRef());
        assertThat(delivered.findForRepository(unmonitored.getId(), repository, kind))
                .isEmpty();
        assertThat(delivered.findForRepository(workspace.getId(), Unique.id(), kind))
                .isEmpty();
        assertThat(delivered.findForRepository(workspace.getId(), repository, new ItemKind("scm.issue")))
                .isEmpty();
    }

    private FeedbackCopy deliveredReceipt(
            long targetWorkspaceId, long targetDeveloperId, long repositoryId, long pullRequestId) {
        long parent = Objects.requireNonNull(jdbc.queryForObject(
                "INSERT INTO item(workspace_id,kind,source_id,created_at) VALUES"
                        + " (?,'scm.repository',?,?) RETURNING id",
                Long.class,
                targetWorkspaceId,
                repositoryId,
                Timestamp.from(AT)));
        long work = Objects.requireNonNull(jdbc.queryForObject(
                "INSERT INTO item(workspace_id,kind,source_id,parent_id,created_at)"
                        + " VALUES (?,'scm.pull_request',?,?,?) RETURNING id",
                Long.class,
                targetWorkspaceId,
                pullRequestId,
                parent,
                Timestamp.from(AT)));
        var review = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO"
                        + " review(id,workspace_id,item_id,kind,item_version,origin,status,ordered_at,created_at,version_kind,audience)"
                        + " VALUES (?,?,?,'ITEM','v1','REQUEST','RUNNING',?,?,'ITEM_REVISION','PERSONAL')",
                review,
                targetWorkspaceId,
                work,
                Timestamp.from(AT),
                Timestamp.from(AT));
        var piece = feedback.saveAndFlush(Feedback.builder()
                .id(UUID.randomUUID())
                .workspaceId(targetWorkspaceId)
                .reviewId(review)
                .itemId(work)
                .developerId(targetDeveloperId)
                .destination(FeedbackDestination.ON_WORK)
                .state(FeedbackState.DELIVERED)
                .body("Add a focused regression test.")
                .createdAt(AT)
                .deliveredAt(AT)
                .build());
        var copyId = FeedbackIds.copy(piece.getId(), FeedbackCopyKind.SUMMARY, 0);
        return copies.saveAndFlush(FeedbackCopy.builder()
                .id(copyId)
                .workspaceId(targetWorkspaceId)
                .feedbackId(piece.getId())
                .kind(FeedbackCopyKind.SUMMARY)
                .position(0)
                .state(FeedbackCopyState.POSTED)
                .writeKey(copyId.toString())
                .writeMarker(FeedbackTestMarkers.copyMarker(copyId))
                .writeStartedAt(AT)
                .postedAt(AT)
                .externalRef("copy-" + copyId)
                .createdAt(AT)
                .build());
    }

    private void currentResultOnNewWork(Result template, Instant recordedAt) {
        long nextItem = Objects.requireNonNull(jdbc.queryForObject(
                "INSERT INTO item(workspace_id,kind,source_id,created_at) VALUES"
                        + " (?,'scm.pull_request',?,?) RETURNING id",
                Long.class,
                workspace.getId(),
                Unique.id(),
                Timestamp.from(AT)));
        var nextReview = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO"
                        + " review(id,workspace_id,item_id,kind,item_version,origin,status,ordered_at,created_at,version_kind,audience)"
                        + " SELECT"
                        + " ?,workspace_id,?,'ITEM',item_version,origin,status,ordered_at,created_at,version_kind,audience"
                        + " FROM review WHERE workspace_id=? AND id=?",
                nextReview,
                nextItem,
                workspace.getId(),
                template.getReviewId());
        jdbc.update(
                "INSERT INTO"
                        + " review_practice(review_id,practice_id,workspace_id,practice_version_id,status,method,level)"
                        + " SELECT ?,practice_id,workspace_id,practice_version_id,status,method,level FROM"
                        + " review_practice WHERE workspace_id=? AND review_id=? AND practice_id=?",
                nextReview,
                workspace.getId(),
                template.getReviewId(),
                template.getPracticeId());
        jdbc.update(
                "INSERT INTO"
                        + " review_item(review_id,practice_id,item_id,workspace_id,item_version,state)"
                        + " VALUES (?,?,?,?,'v1','LISTED')",
                nextReview,
                template.getPracticeId(),
                nextItem,
                workspace.getId());
        results.saveAndFlush(resultBuilder(template)
                .id(UUID.randomUUID())
                .itemId(nextItem)
                .reviewId(nextReview)
                .recordedAt(recordedAt)
                .build());
    }
}
