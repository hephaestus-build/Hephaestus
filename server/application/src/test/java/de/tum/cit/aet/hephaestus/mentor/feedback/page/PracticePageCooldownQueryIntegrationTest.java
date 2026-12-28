package de.tum.cit.aet.hephaestus.mentor.feedback.page;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.mentor.feedback.AbstractFeedbackIntegrationTest;
import de.tum.cit.aet.hephaestus.mentor.feedback.Feedback;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackBasisRepository;
import de.tum.cit.aet.hephaestus.mentor.feedback.PreviousPracticePageFeedback;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackPractices;
import de.tum.cit.aet.hephaestus.practices.contract.Practices;
import de.tum.cit.aet.hephaestus.reviews.model.ResultFacts;
import de.tum.cit.aet.hephaestus.reviews.result.FeedbackViews;
import de.tum.cit.aet.hephaestus.reviews.result.FeedbackViews.OpportunityRequest;
import de.tum.cit.aet.hephaestus.reviews.result.PageResults;
import de.tum.cit.aet.hephaestus.reviews.result.ResultFactsQuery;
import de.tum.cit.aet.hephaestus.reviews.result.ResultVisibilityPolicy;
import de.tum.cit.aet.hephaestus.reviews.result.trend.WorkResolution;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.testconfig.SqlStatementCounter;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.RecipientWork;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatchers;
import org.springframework.beans.factory.annotation.Autowired;

class PracticePageCooldownQueryIntegrationTest extends AbstractFeedbackIntegrationTest {

    @Autowired
    private PageResults pageResults;

    @Autowired
    private FeedbackViews feedbackViews;

    @Autowired
    Practices practices;

    @Autowired
    PreviousPracticePageFeedback previous;

    @Autowired
    SqlStatementCounter statements;

    @Test
    void shouldKeepSeparateCardsForTheSamePracticeWithoutCollapsingTheirIds() {
        var a = piece(FeedbackDestination.PRACTICE_PAGE, FeedbackState.READY, null);
        var b = piece(FeedbackDestination.PRACTICE_PAGE, FeedbackState.DELIVERED, AT);
        var result = result();
        var lookup = statements.measure(
                () -> previous.find(workspace.getId(), developerId, result.getPracticeId(), null, AT, null));
        assertThat(lookup.value()).isEmpty();
        assertThat(lookup.statements()).isEqualTo(1);
        bind(a, result);
        bind(b, result);
        assertThat(latest(result.getPracticeId())).hasSize(1);
        assertThat(feedback.findById(a.getId())).isPresent();
        assertThat(feedback.findById(b.getId())).isPresent();
    }

    /** A card that waited at the stop is never sent, so it must not hold back the next card after the resume. */
    @Test
    void shouldSkipACardThatWaitedWhenItsPracticeWasStopped() {
        var read = piece(FeedbackDestination.PRACTICE_PAGE, FeedbackState.DELIVERED, AT);
        var result = result();
        bind(read, result);
        // The one that waits is the newer one, so only the time of the stop can leave it out.
        var waiting = feedback.saveAndFlush(Feedback.builder()
                .id(UUID.randomUUID())
                .workspaceId(workspace.getId())
                .reviewId(reviewId)
                .itemKind("scm.pull_request")
                .itemId(itemId)
                .developerId(developerId)
                .destination(FeedbackDestination.PRACTICE_PAGE)
                .state(FeedbackState.READY)
                .body("Add a focused regression test.")
                .createdAt(AT.plusSeconds(60))
                .build());
        bind(waiting, result);
        assertThat(latest(result.getPracticeId())).extracting(Feedback::getId).containsExactly(waiting.getId());

        stoppedAt(result.getPracticeId(), AT.plusSeconds(120));
        assertThat(latest(result.getPracticeId())).extracting(Feedback::getId).containsExactly(read.getId());

        stoppedAt(result.getPracticeId(), AT.plusSeconds(30));
        assertThat(latest(result.getPracticeId()))
                .as("a card from after the stop counts")
                .extracting(Feedback::getId)
                .containsExactly(waiting.getId());
    }

    private List<Feedback> latest(long practiceId) {
        var practice = Objects.requireNonNull(
                practices.practices(workspace.getId(), Set.of(practiceId)).get(practiceId));
        return feedback.findLatestPracticePage(workspace.getId(), developerId, practice.id(), practice.stoppedAt());
    }

    private void stoppedAt(long practiceId, Instant at) {
        jdbc.update("UPDATE practice SET stopped_at=? WHERE id=?", Timestamp.from(at), practiceId);
    }

    @Test
    void shouldResolveEachCardOfOnePracticeFromItsOwnPreparationTime() {
        var older = piece(FeedbackDestination.PRACTICE_PAGE, FeedbackState.DELIVERED, AT);
        var newer = piece(FeedbackDestination.PRACTICE_PAGE, FeedbackState.READY, null);
        var first = result();
        bind(older, first);
        bind(newer, first);
        var clean = List.of(
                laterResult(first, ResultOutcome.MET, AT.plusSeconds(60)),
                laterResult(first, ResultOutcome.MET, AT.plusSeconds(120)),
                laterResult(first, ResultOutcome.MET, AT.plusSeconds(180)),
                laterResult(first, ResultOutcome.MET, AT.plusSeconds(240)),
                laterResult(first, ResultOutcome.MET, AT.plusSeconds(300)));
        var opportunities = pageResults.later(
                workspace.getId(), List.of(developerId), List.of(first.getPracticeId()), AT, AT.plusSeconds(3600));

        clearInvocations(productItems);
        var resolved = feedbackViews.opportunities(
                workspace.getId(),
                opportunities,
                List.of(
                        new OpportunityRequest(older.getId(), first.getPracticeId(), developerId, AT),
                        new OpportunityRequest(
                                newer.getId(), first.getPracticeId(), developerId, AT.plusSeconds(150))));

        assertThat(resolved).containsOnlyKeys(older.getId(), newer.getId());
        assertThat(resolved.keySet()).containsExactly(older.getId(), newer.getId());
        var ofOlder = Objects.requireNonNull(resolved.get(older.getId()));
        assertThat(ofOlder.resolvedAt()).isEqualTo(AT.plusSeconds(180));
        assertThat(ofOlder.cleanWork())
                .extracting(WorkResolution.Work::resultId)
                .containsExactly(
                        clean.get(0).getId(), clean.get(1).getId(), clean.get(2).getId());
        var ofNewer = Objects.requireNonNull(resolved.get(newer.getId()));
        assertThat(ofNewer.resolvedAt()).isEqualTo(AT.plusSeconds(300));
        assertThat(ofNewer.cleanWork())
                .extracting(WorkResolution.Work::resultId)
                .containsExactly(
                        clean.get(2).getId(), clean.get(3).getId(), clean.get(4).getId());
        // The caller's permission check already read the sources, so the resolution reads no freshness.
        verify(productItems, never()).read(any(ItemRef.class), any(), any(), any());
    }

    @Test
    void shouldResolveEachCardAfterItsOwnPreparationFromPermittedWorkOnly() {
        var older = piece(FeedbackDestination.PRACTICE_PAGE, FeedbackState.DELIVERED, AT);
        var newer = Feedback.builder()
                .id(UUID.randomUUID())
                .workspaceId(workspace.getId())
                .developerId(developerId)
                .createdAt(AT.plusSeconds(150))
                .build();
        var first = result();
        laterResult(first, ResultOutcome.MET, AT.plusSeconds(60));
        var denied = laterResult(first, ResultOutcome.MET, AT.plusSeconds(120));
        laterResult(first, ResultOutcome.MET, AT.plusSeconds(180));
        laterResult(first, ResultOutcome.MET, AT.plusSeconds(240));
        laterResult(first, ResultOutcome.MET, AT.plusSeconds(300));
        var visibility = mock(ResultVisibilityPolicy.class);
        when(visibility.permitsAll(
                        eq(workspace.getId()), anyCollection(), eq(SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY)))
                .thenAnswer(call -> call.<Collection<ResultFacts>>getArgument(1).stream()
                        .map(ResultFacts::id)
                        .filter(id -> !id.equals(denied.getId()))
                        .collect(Collectors.toSet()));
        var recipient = mock(RecipientWork.class);
        when(recipient.read(eq(workspace.getId()), ArgumentMatchers.anyLong(), anyCollection()))
                .thenAnswer(
                        call -> new RecipientWork.Facts(Set.copyOf(call.<Collection<Long>>getArgument(2)), Map.of()));
        var page = new PracticePageFeedbackBasis(
                mock(FeedbackBasisRepository.class),
                mock(ResultFactsQuery.class),
                pageResults,
                mock(Practices.class),
                mock(FeedbackPractices.class),
                visibility,
                feedbackViews,
                mock(Removals.class),
                recipient);
        var support = List.of(first.facts());

        var resolved = page.workResolutions(
                workspace.getId(),
                List.of(older, newer),
                Map.of(older.getId(), support, newer.getId(), support),
                Map.of(),
                AT.plusSeconds(3600));

        assertThat(Objects.requireNonNull(resolved.get(older.getId())).resolvedAt())
                .as("the denied result is not one of the three clean ones")
                .isEqualTo(AT.plusSeconds(240));
        assertThat(Objects.requireNonNull(resolved.get(newer.getId())).resolvedAt())
                .as("work from before the card was prepared does not count")
                .isEqualTo(AT.plusSeconds(300));
    }
}
