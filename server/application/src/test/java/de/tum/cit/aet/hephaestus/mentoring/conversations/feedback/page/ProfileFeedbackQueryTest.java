package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.page;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.DeliveredFeedback;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.response.FeedbackResponseRepository;
import de.tum.cit.aet.hephaestus.reviews.checks.model.CheckFacts;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CurrentDeveloperLookup;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.ProfileChangeResolvedBy;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.CheckView;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.CheckViewQuery;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.history.OverviewWindow;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.history.ProfileFeedbackFacts;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.history.ProfileFeedbackFacts.Closure;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.history.ProfileFeedbackFacts.RecentFeedback;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.trend.WorkResolution;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.mockito.quality.Strictness;

class ProfileFeedbackQueryTest extends BaseUnitTest {

    private static final long WS = 3L;
    private static final long ACCOUNT = 9L;
    private static final Instant NOW = Instant.parse("2026-12-18T12:00:00Z");
    private static final OverviewWindow WINDOW = new OverviewWindow(NOW.minus(Duration.ofDays(7)), NOW);

    private final DeliveredFeedback feedback = mock(DeliveredFeedback.class);
    private final PracticePageFeedbackBasis basis = mock(PracticePageFeedbackBasis.class);
    private final CheckViewQuery views = mock(CheckViewQuery.class);
    private final FeedbackResponseRepository responses = mock(FeedbackResponseRepository.class);
    private final PracticePageFeedbackService page = mock(PracticePageFeedbackService.class);
    private final ProfileFeedbackFacts facts = new ProfileFeedbackQuery(feedback, basis, views, responses, page);

    @Test
    void shouldKeepTheReadOrderAndDropFeedbackOlderThanTheLookBack() {
        var atTheStart = piece(WINDOW.since());
        var old = piece(NOW.minus(OverviewWindow.LOOKBACK).minusSeconds(1));
        var atTheEnd = piece(WINDOW.until());

        var beforeTheWindow = piece(WINDOW.since().minusSeconds(1));
        show(List.of(atTheStart, old, atTheEnd, beforeTheWindow));

        var found = facts.find(WS, ACCOUNT, NOW, WINDOW);

        assertThat(found.recent()).containsExactly(recent(atTheStart), recent(atTheEnd), recent(beforeTheWindow));
        // The window is (since, until]: only the review whose feedback was created at its end counts as new.
        assertThat(found.reviewedAtByRun())
                .containsExactlyEntriesOf(Map.of(atTheEnd.check().reviewId(), WINDOW.until()));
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
        show(recent);
        var shown =
                recent.stream().collect(Collectors.toMap(DeliveredFeedback.Card::id, card -> List.of(card.check())));
        // The developer answered before the practice changed; a changed practice has no work resolution.
        var changed = Map.of(byDeveloper.id(), t.plusSeconds(300), byPractice.id(), t.plusSeconds(400));
        when(basis.practiceChangedAt(shown)).thenReturn(changed);
        var resolutions = Map.of(
                byWork.id(), resolvedAt(t.plusSeconds(100)),
                tie.id(), resolvedAt(t.plusSeconds(500)),
                open.id(), WorkResolution.NONE);
        when(basis.workResolutions(WS, recent, changed, WINDOW.until())).thenReturn(resolutions);
        // The open feedback was resolved when the window started, so the profile reports that it opened again.
        var before = Map.of(open.id(), resolvedAt(t.minusSeconds(100)));
        when(basis.workResolutions(WS, recent, changed, WINDOW.since())).thenReturn(before);
        var answers = List.of(
                addressed(byDeveloper, t.plusSeconds(200)),
                addressed(tie, t.plusSeconds(500)),
                addressed(byWork, t.plusSeconds(600)));
        when(responses.addressed(
                        WS, recent.stream().map(DeliveredFeedback.Card::id).toList(), WINDOW.until()))
                .thenReturn(answers);

        var found = facts.find(WS, ACCOUNT, NOW, WINDOW);

        assertThat(found.closures())
                .containsExactlyInAnyOrderEntriesOf(Map.of(
                        byWork.id(), new Closure(t.plusSeconds(100), ProfileChangeResolvedBy.WORK),
                        byDeveloper.id(), new Closure(t.plusSeconds(200), ProfileChangeResolvedBy.DEVELOPER),
                        byPractice.id(), new Closure(t.plusSeconds(400), null),
                        // The same instant: the work closed it first.
                        tie.id(), new Closure(t.plusSeconds(500), ProfileChangeResolvedBy.WORK)));
        assertThat(found.resolutionByFeedback()).isEqualTo(resolutions);
        assertThat(found.resolutionBeforeByFeedback()).isEqualTo(before);
        assertThat(found.addressed()).containsExactlyInAnyOrder(byDeveloper.id(), tie.id(), byWork.id());
    }

    @Test
    void shouldReadOpenFeedbackOnlyForTheSignedInDeveloper() {
        var reader = mock(CurrentDeveloperLookup.class);
        when(reader.currentDeveloperIdElseThrow()).thenReturn(ACCOUNT);
        var service = new PracticePageFeedbackService(feedback, basis, responses, mock(), reader, Clock.systemUTC());

        assertThat(service.countOpen(WS, Set.of(ACCOUNT + 1))).isEmpty();
        verifyNoInteractions(feedback);
        assertThat(service.countOpen(WS, Set.of(ACCOUNT, ACCOUNT + 1))).containsExactlyEntriesOf(Map.of(ACCOUNT, 0));
        verify(feedback).read(WS, ACCOUNT);
        verifyNoMoreInteractions(feedback);
    }

    @Test
    void shouldCountOpenFeedbackAsTheDevelopersOwnPageDoes() {
        when(page.countOpen(WS, Set.of(ACCOUNT))).thenReturn(Map.of(ACCOUNT, 2));

        assertThat(facts.countOpen(WS, Set.of(ACCOUNT))).containsExactlyEntriesOf(Map.of(ACCOUNT, 2));
    }

    private static DeliveredFeedback.Card piece(Instant createdAt) {
        var piece = mock(DeliveredFeedback.Card.class, withSettings().strictness(Strictness.LENIENT));
        var check = mock(CheckFacts.class, withSettings().strictness(Strictness.LENIENT));
        when(check.id()).thenReturn(UUID.randomUUID());
        when(check.reviewId()).thenReturn(UUID.randomUUID());
        when(piece.id()).thenReturn(UUID.randomUUID());
        when(piece.check()).thenReturn(check);
        when(piece.at()).thenReturn(createdAt);
        return piece;
    }

    private static RecentFeedback recent(DeliveredFeedback.Card piece) {
        return new RecentFeedback(piece.id(), piece.check().reviewId());
    }

    private void show(List<DeliveredFeedback.Card> cards) {
        when(feedback.read(WS, ACCOUNT)).thenReturn(cards);
        var visible = cards.stream()
                .map(card -> {
                    var view = mock(CheckView.class);
                    var check = card.check();
                    when(view.check()).thenReturn(check);
                    return view;
                })
                .toList();
        when(views.viewsOnDemand(eq(WS), anyCollection())).thenReturn(visible);
    }

    private static WorkResolution resolvedAt(Instant at) {
        return new WorkResolution(List.of(), at, List.of());
    }

    private static FeedbackResponseRepository.AddressedFeedback addressed(DeliveredFeedback.Card piece, Instant at) {
        var id = piece.id();
        var row = mock(
                FeedbackResponseRepository.AddressedFeedback.class,
                withSettings().strictness(Strictness.LENIENT));
        when(row.getFeedbackId()).thenReturn(id);
        when(row.getCreatedAt()).thenReturn(at);
        return row;
    }
}
