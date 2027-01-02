package de.tum.cit.aet.hephaestus.reviews.runs.checks.history;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.queries.ItemRefDTO;
import de.tum.cit.aet.hephaestus.reviews.checks.history.dto.ProfileChangeDTO;
import de.tum.cit.aet.hephaestus.reviews.checks.model.CheckFacts;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.ProfileChangeResolvedBy;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.ProfileChangeType;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewTestData;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.CheckView;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.history.ProfileFeedbackFacts.Closure;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.history.ProfileFeedbackFacts.Facts;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.history.ProfileFeedbackFacts.RecentFeedback;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.trend.WorkResolution;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.trend.WorkResolution.Work;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.quality.Strictness;

class ProfileChangeQueryFeedbackTest extends BaseUnitTest {

    private static final Instant NOW = Instant.parse("2026-12-18T12:00:00Z");
    private static final OverviewWindow WINDOW = new OverviewWindow(NOW.minus(Duration.ofDays(7)), NOW);

    private final List<CheckView> evidence = List.of(view());

    @Test
    void shouldReportAFallBackOnlyWhileNoPracticeChangeClosedTheFeedback() {
        var id = UUID.randomUUID();
        var start = new WorkResolution(List.of(work(WINDOW.since().minusSeconds(3600))), null, List.of());
        var end =
                new WorkResolution(List.of(), null, List.of(work(WINDOW.since().plusSeconds(3600))));
        var open = facts(List.of(id), Map.of(id, end), Map.of(id, start), Set.of(), Map.of());
        var closedByPractice = facts(
                List.of(id),
                Map.of(id, end),
                Map.of(id, start),
                Set.of(),
                Map.of(id, new Closure(WINDOW.since().plusSeconds(7200), null)));

        assertThat(ProfileChangeQuery.feedbackChanges(open, WINDOW, Map.of()))
                .extracting(ProfileChangeDTO::type)
                .containsExactly(ProfileChangeType.FEEDBACK_RESET);
        // Closed by a change to the practice: neither a fall-back nor a resolution.
        assertThat(ProfileChangeQuery.feedbackChanges(closedByPractice, WINDOW, Map.of()))
                .isEmpty();
    }

    @Test
    void shouldReportResolutionsInsideTheWindowInResolutionThenAddressedOrder() {
        var byWork = UUID.randomUUID();
        var byDeveloper = UUID.randomUUID();
        var atTheStart = UUID.randomUUID();
        var resolutions = new LinkedHashMap<UUID, WorkResolution>();
        resolutions.put(atTheStart, new WorkResolution(List.of(), WINDOW.since(), List.of()));
        resolutions.put(byWork, new WorkResolution(List.of(), WINDOW.since().plusSeconds(60), List.of()));
        var facts = facts(
                List.of(byDeveloper, byWork, atTheStart),
                resolutions,
                Map.of(),
                new LinkedHashSet<>(List.of(byDeveloper)),
                Map.of(
                        byWork, new Closure(WINDOW.since().plusSeconds(60), ProfileChangeResolvedBy.WORK),
                        byDeveloper, new Closure(WINDOW.until(), ProfileChangeResolvedBy.DEVELOPER),
                        // The window is (since, until]: a closure at its start is not in it.
                        atTheStart, new Closure(WINDOW.since(), ProfileChangeResolvedBy.WORK)));

        assertThat(ProfileChangeQuery.feedbackChanges(facts, WINDOW, Map.of()))
                .extracting(ProfileChangeDTO::type, ProfileChangeDTO::feedbackId, ProfileChangeDTO::resolvedBy)
                .containsExactly(
                        tuple(ProfileChangeType.FEEDBACK_RESOLVED, byWork, ProfileChangeResolvedBy.WORK),
                        tuple(ProfileChangeType.FEEDBACK_RESOLVED, byDeveloper, ProfileChangeResolvedBy.DEVELOPER));
    }

    private Facts facts(
            List<UUID> recent,
            Map<UUID, WorkResolution> atTheEnd,
            Map<UUID, WorkResolution> atTheStart,
            Set<UUID> addressed,
            Map<UUID, Closure> closures) {
        var evidenceByFeedback = new LinkedHashMap<UUID, List<CheckView>>();
        recent.forEach(id -> evidenceByFeedback.put(id, evidence));
        return new Facts(
                recent.stream()
                        .map(id -> new RecentFeedback(id, UUID.randomUUID()))
                        .toList(),
                Map.of(),
                evidenceByFeedback,
                atTheEnd,
                atTheStart,
                addressed,
                closures);
    }

    private static Work work(Instant at) {
        return new Work(new ItemKind("github.issue"), 11L, UUID.randomUUID(), UUID.randomUUID(), at);
    }

    private static CheckView view() {
        var practice = ReviewTestData.practice(1, 1, "tests");
        var item = mock(ItemRefDTO.class, withSettings().strictness(Strictness.LENIENT));
        when(item.kind()).thenReturn("github.issue");
        var check = mock(CheckFacts.class, withSettings().strictness(Strictness.LENIENT));
        when(check.itemId()).thenReturn(11L);
        when(check.reviewId()).thenReturn(UUID.randomUUID());
        when(check.id()).thenReturn(UUID.randomUUID());
        when(check.recordedAt()).thenReturn(WINDOW.since().plusSeconds(10));
        var view = mock(CheckView.class, withSettings().strictness(Strictness.LENIENT));
        when(view.practice()).thenReturn(practice);
        when(view.item()).thenReturn(item);
        when(view.check()).thenReturn(check);
        return view;
    }
}
