package de.tum.cit.aet.hephaestus.mentor.practices.feedback.page;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

import de.tum.cit.aet.hephaestus.delivery.practices.spi.FeedbackDecisionAction;
import de.tum.cit.aet.hephaestus.mentor.practices.feedback.Feedback;
import de.tum.cit.aet.hephaestus.mentor.practices.feedback.FeedbackRepository;
import de.tum.cit.aet.hephaestus.mentor.practices.feedback.decision.FeedbackDecisionRepository;
import de.tum.cit.aet.hephaestus.mentor.practices.feedback.response.FeedbackResponseRepository;
import de.tum.cit.aet.hephaestus.reviews.practices.model.ResultFacts;
import de.tum.cit.aet.hephaestus.reviews.practices.profile.OverviewWindow;
import de.tum.cit.aet.hephaestus.reviews.practices.profile.ProfileFeedbackFacts;
import de.tum.cit.aet.hephaestus.reviews.practices.profile.ProfileFeedbackFacts.Closure;
import de.tum.cit.aet.hephaestus.reviews.practices.profile.ProfileFeedbackFacts.RecentFeedback;
import de.tum.cit.aet.hephaestus.reviews.practices.result.ResultViewQuery;
import de.tum.cit.aet.hephaestus.reviews.practices.result.trend.WorkResolution;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ProfileChangeResolvedBy;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.quality.Strictness;

class ProfileFeedbackQueryTest extends BaseUnitTest {

    private static final long WS = 3L;
    private static final long ACCOUNT = 9L;
    private static final Instant NOW = Instant.parse("2026-12-18T12:00:00Z");
    private static final OverviewWindow WINDOW = new OverviewWindow(NOW.minus(Duration.ofDays(7)), NOW);

    private final FeedbackRepository feedback = mock(FeedbackRepository.class);
    private final FeedbackDecisionRepository decisions = mock(FeedbackDecisionRepository.class);
    private final PracticePageFeedbackBasis basis = mock(PracticePageFeedbackBasis.class);
    private final ResultViewQuery views = mock(ResultViewQuery.class);
    private final FeedbackResponseRepository responses = mock(FeedbackResponseRepository.class);
    private final PracticePageFeedbackService page = mock(PracticePageFeedbackService.class);
    private final ProfileFeedbackFacts facts =
            new ProfileFeedbackQuery(feedback, decisions, basis, views, responses, page);

    @Test
    void shouldKeepTheReadOrderAndDropFeedbackOlderThanTheLookBackOrWithdrawn() {
        var atTheStart = piece(WINDOW.since());
        var old = piece(NOW.minus(OverviewWindow.LOOKBACK).minusSeconds(1));
        var atTheEnd = piece(WINDOW.until());
        var withdrawn = piece(NOW.minusSeconds(60));
        var beforeTheWindow = piece(WINDOW.since().minusSeconds(1));
        var visibility = List.of(
                decision(withdrawn, FeedbackDecisionAction.WITHDRAW),
                decision(atTheEnd, FeedbackDecisionAction.RESTORE));
        when(feedback.findReadablePracticePage(WS, List.of(ACCOUNT)))
                .thenReturn(List.of(atTheStart, old, atTheEnd, withdrawn, beforeTheWindow));
        when(decisions.findCurrentVisibilityForFeedbackIds(eq(WS), anyCollection()))
                .thenReturn(visibility);

        var found = facts.find(WS, ACCOUNT, NOW, WINDOW);

        assertThat(found.recent()).containsExactly(recent(atTheStart), recent(atTheEnd), recent(beforeTheWindow));
        // The window is (since, until]: only the review whose feedback was created at its end counts as new.
        assertThat(found.reviewedAtByRun()).containsExactlyEntriesOf(Map.of(atTheEnd.getReviewId(), WINDOW.until()));
    }

    @Test
    void shouldCloseEachFeedbackTheEarliestWayAndLeaveOpenFeedbackOut() {
        var t = WINDOW.since();
        var byWork = piece(t.plusSeconds(1));
        var byDeveloper = piece(t.plusSeconds(2));
        var byPractice = piece(t.plusSeconds(3));
        var tie = piece(t.plusSeconds(4));
        var open = piece(t.plusSeconds(5));
        var recent = List.of(byWork, byDeveloper, byPractice, tie, open);
        when(feedback.findReadablePracticePage(WS, List.of(ACCOUNT))).thenReturn(recent);
        Map<UUID, List<ResultFacts>> shown = Map.of();
        when(basis.cardEvidence(WS, recent)).thenReturn(shown);
        // The developer answered before the practice changed; a changed practice has no work resolution.
        var changed = Map.of(byDeveloper.getId(), t.plusSeconds(300), byPractice.getId(), t.plusSeconds(400));
        when(basis.practiceChangedAt(shown)).thenReturn(changed);
        var resolutions = Map.of(
                byWork.getId(), resolvedAt(t.plusSeconds(100)),
                tie.getId(), resolvedAt(t.plusSeconds(500)),
                open.getId(), WorkResolution.NONE);
        when(basis.workResolutions(WS, recent, shown, changed, WINDOW.until())).thenReturn(resolutions);
        // The open feedback was resolved when the window started, so the profile reports that it opened again.
        var before = Map.of(open.getId(), resolvedAt(t.minusSeconds(100)));
        when(basis.workResolutions(WS, recent, shown, changed, WINDOW.since())).thenReturn(before);
        var answers = List.of(
                addressed(byDeveloper, t.plusSeconds(200)),
                addressed(tie, t.plusSeconds(500)),
                addressed(byWork, t.plusSeconds(600)));
        when(responses.addressed(WS, recent.stream().map(Feedback::getId).toList(), WINDOW.until()))
                .thenReturn(answers);

        var found = facts.find(WS, ACCOUNT, NOW, WINDOW);

        assertThat(found.closures())
                .containsExactlyInAnyOrderEntriesOf(Map.of(
                        byWork.getId(), new Closure(t.plusSeconds(100), ProfileChangeResolvedBy.WORK),
                        byDeveloper.getId(), new Closure(t.plusSeconds(200), ProfileChangeResolvedBy.DEVELOPER),
                        byPractice.getId(), new Closure(t.plusSeconds(400), null),
                        // The same instant: the work closed it first.
                        tie.getId(), new Closure(t.plusSeconds(500), ProfileChangeResolvedBy.WORK)));
        assertThat(found.resolutionByFeedback()).isEqualTo(resolutions);
        assertThat(found.resolutionBeforeByFeedback()).isEqualTo(before);
        assertThat(found.addressed()).containsExactlyInAnyOrder(byDeveloper.getId(), tie.getId(), byWork.getId());
    }

    @Test
    void shouldCountOpenFeedbackAsTheDevelopersOwnPageDoes() {
        when(page.countOpen(WS, Set.of(ACCOUNT))).thenReturn(Map.of(ACCOUNT, 2));

        assertThat(facts.countOpen(WS, Set.of(ACCOUNT))).containsExactlyEntriesOf(Map.of(ACCOUNT, 2));
    }

    private static Feedback piece(Instant createdAt) {
        var piece = mock(Feedback.class, withSettings().strictness(Strictness.LENIENT));
        when(piece.getId()).thenReturn(UUID.randomUUID());
        when(piece.getReviewId()).thenReturn(UUID.randomUUID());
        when(piece.getCreatedAt()).thenReturn(createdAt);
        return piece;
    }

    private static RecentFeedback recent(Feedback piece) {
        return new RecentFeedback(piece.getId(), piece.getReviewId());
    }

    private static FeedbackDecisionRepository.Visibility decision(Feedback piece, FeedbackDecisionAction action) {
        var id = piece.getId();
        var row =
                mock(FeedbackDecisionRepository.Visibility.class, withSettings().strictness(Strictness.LENIENT));
        when(row.getFeedbackId()).thenReturn(id);
        when(row.getAction()).thenReturn(action);
        return row;
    }

    private static WorkResolution resolvedAt(Instant at) {
        return new WorkResolution(List.of(), at, List.of());
    }

    private static FeedbackResponseRepository.AddressedFeedback addressed(Feedback piece, Instant at) {
        var id = piece.getId();
        var row = mock(
                FeedbackResponseRepository.AddressedFeedback.class,
                withSettings().strictness(Strictness.LENIENT));
        when(row.getFeedbackId()).thenReturn(id);
        when(row.getCreatedAt()).thenReturn(at);
        return row;
    }
}
