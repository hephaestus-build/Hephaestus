package de.tum.cit.aet.hephaestus.mentoring.feedback.page;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import de.tum.cit.aet.hephaestus.mentoring.feedback.AbstractFeedbackIntegrationTest;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.reviews.model.CheckFacts;
import de.tum.cit.aet.hephaestus.reviews.check.FeedbackViews;
import de.tum.cit.aet.hephaestus.reviews.check.FeedbackViews.OpportunityRequest;
import de.tum.cit.aet.hephaestus.reviews.check.PageChecks;
import de.tum.cit.aet.hephaestus.reviews.check.trend.WorkResolution;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.reviews.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

class PracticePageFeedbackWorkResolutionIntegrationTest extends AbstractFeedbackIntegrationTest {

    @Autowired
    private PageChecks pageChecks;

    @Autowired
    private FeedbackViews feedbackViews;

    @Test
    void shouldOfferNoResultRecordedAtTheCutoff() {
        var parent = piece(FeedbackDestination.PRACTICE_PAGE, FeedbackState.READY, null);
        var check = check();
        bind(parent, check);
        occasionedByTheWork();
        assertThat(later(AT.minusSeconds(1), AT.plusSeconds(3600), check.getPracticeId()))
                .extracting(CheckFacts::id)
                .containsExactly(check.getId());
        assertThat(later(AT, AT.plusSeconds(3600), check.getPracticeId())).isEmpty();
    }

    @Test
    void shouldOfferAResultAfterAnAcceptedMark() {
        var check = check();
        jdbc.update(
                "INSERT INTO"
                        + " check_mark(id,workspace_id,check_id,kind,reason,created_by_id,created_at)"
                        + " VALUES (?,?,?,'ACCEPTED','Accepted for this change.',?,?)",
                UUID.randomUUID(),
                workspace.getId(),
                check.getId(),
                developerId,
                Timestamp.from(AT));
        occasionedByTheWork();
        assertThat(later(AT.minusSeconds(1), AT.plusSeconds(1), check.getPracticeId()))
                .extracting(CheckFacts::id)
                .containsExactly(check.getId());
    }

    @Test
    void shouldOfferOnlyLaterWorkThatCanCloseTheCard() {
        var check = check();
        assertThat(later(AT.minusSeconds(1), AT.plusSeconds(1), check.getPracticeId()))
                .as("requested work never closes a card")
                .isEmpty();
        occasionedByTheWork();
        assertThat(later(AT.minusSeconds(1), AT.plusSeconds(1), check.getPracticeId() + 1))
                .as("another practice's check")
                .isEmpty();
        // Result facts are immutable to the application; only a test fixture rewrites one into migrated history.
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            jdbc.execute("SET LOCAL session_replication_role=replica");
            jdbc.update("UPDATE review_check SET evidence_version=0 WHERE id=?", check.getId());
        });
        assertThat(later(AT.minusSeconds(1), AT.plusSeconds(1), check.getPracticeId()))
                .as("migrated history")
                .isEmpty();
    }

    @Test
    void shouldOfferOnlyResultsStrictlyBetweenTheBoundsOldestFirst() {
        var first = check();
        var start = laterCheck(first, CheckOutcome.MET, AT.plusSeconds(60));
        var tiedA = laterCheck(first, CheckOutcome.MET, AT.plusSeconds(120));
        var tiedB = laterCheck(first, CheckOutcome.MET, AT.plusSeconds(120));
        var end = laterCheck(first, CheckOutcome.MET, AT.plusSeconds(180));
        // PostgreSQL orders UUIDs by their bytes, which is the order of their lowercase text.
        var tied = Stream.of(tiedA.getId(), tiedB.getId())
                .sorted(Comparator.comparing(UUID::toString))
                .toList();

        assertThat(later(AT.plusSeconds(60), AT.plusSeconds(180), first.getPracticeId()))
                .as("a check recorded at either bound is not later work; equal times follow the check id")
                .extracting(CheckFacts::id)
                .containsExactlyElementsOf(tied);
        assertThat(later(AT.plusSeconds(59), AT.plusSeconds(181), first.getPracticeId()))
                .extracting(CheckFacts::id)
                .containsExactly(start.getId(), tied.get(0), tied.get(1), end.getId());
    }

    @Test
    void shouldResolveAtTheThirdCleanItemAfterAProblemResetsTheRun() {
        var parent = piece(FeedbackDestination.PRACTICE_PAGE, FeedbackState.READY, null);
        var first = check();
        bind(parent, first);
        laterCheck(first, CheckOutcome.MET, AT.plusSeconds(60));
        var problem = laterCheck(first, CheckOutcome.NOT_MET, AT.plusSeconds(120));
        var cleanA = laterCheck(first, CheckOutcome.MET, AT.plusSeconds(180));
        var cleanB = laterCheck(first, CheckOutcome.MET, AT.plusSeconds(180));
        var cleanC = laterCheck(first, CheckOutcome.MET, AT.plusSeconds(240));
        var request = new OpportunityRequest(parent.getId(), first.getPracticeId(), developerId, AT);

        var afterProblem = resolve(request, AT.plusSeconds(150));
        assertThat(afterProblem.resolvedAt()).isNull();
        assertThat(afterProblem.cleanWork())
                .as("the problem resets the clean run")
                .isEmpty();
        assertThat(afterProblem.problemWork())
                .extracting(WorkResolution.Work::checkId)
                .containsExactly(problem.getId());

        var twoClean = resolve(request, AT.plusSeconds(240));
        assertThat(twoClean.resolvedAt())
                .as("the end bound leaves out the third clean item")
                .isNull();
        // Two checks at one time are two opportunities, in the order of their work.
        assertThat(twoClean.cleanWork())
                .extracting(WorkResolution.Work::checkId)
                .containsExactly(cleanA.getId(), cleanB.getId());
        assertThat(twoClean.problemWork()).isEmpty();

        clearInvocations(productItems);
        var resolved = resolve(request, AT.plusSeconds(300));
        assertThat(resolved.resolvedAt()).isEqualTo(AT.plusSeconds(240));
        assertThat(resolved.cleanWork())
                .extracting(WorkResolution.Work::checkId)
                .containsExactly(cleanA.getId(), cleanB.getId(), cleanC.getId());
        assertThat(resolved.problemWork()).isEmpty();
        verify(productItems, never()).read(any(ItemRef.class), any(), any(), any());
    }

    private WorkResolution resolve(OpportunityRequest request, Instant to) {
        var opportunities = later(AT, to, request.practiceId());
        return Objects.requireNonNull(feedbackViews
                .opportunities(workspace.getId(), opportunities, List.of(request))
                .get(request.feedbackId()));
    }

    private List<CheckFacts> later(Instant from, Instant to, long practiceId) {
        return pageChecks.later(workspace.getId(), List.of(developerId), List.of(practiceId), from, to);
    }

    private void occasionedByTheWork() {
        jdbc.update("UPDATE review SET origin='EVENT' WHERE workspace_id=? AND id=?", workspace.getId(), reviewId);
    }
}
