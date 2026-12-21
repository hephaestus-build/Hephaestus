package de.tum.cit.aet.hephaestus.reviews.profile;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.practices.spi.ReviewPracticeQueries.PracticeFacts;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewPracticeQueries.PracticeGroupFacts;
import de.tum.cit.aet.hephaestus.reviews.profile.ProfileFeedbackFacts.Closure;
import de.tum.cit.aet.hephaestus.reviews.profile.ProfileFeedbackFacts.Facts;
import de.tum.cit.aet.hephaestus.reviews.profile.ProfileFeedbackFacts.RecentFeedback;
import de.tum.cit.aet.hephaestus.reviews.profile.dto.ProfileChangeDTO;
import de.tum.cit.aet.hephaestus.reviews.result.ResultView;
import de.tum.cit.aet.hephaestus.reviews.result.trend.WorkResolution;
import de.tum.cit.aet.hephaestus.reviews.result.trend.WorkResolution.Work;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewTestData;
import de.tum.cit.aet.hephaestus.reviews.spi.ProfileChangeResolvedBy;
import de.tum.cit.aet.hephaestus.reviews.spi.ProfileChangeType;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.api.ItemRefDTO;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ProfileChangeQueryFeedbackTest extends BaseUnitTest {

    private static final Instant NOW = Instant.parse("2026-12-18T12:00:00Z");
    private static final OverviewWindow WINDOW = new OverviewWindow(NOW.minus(Duration.ofDays(7)), NOW);

    private final List<ProfileEvidence> evidence =
            List.of(new ProfileEvidence(work(WINDOW.since().plusSeconds(10)), "tests", "Tests", null, null));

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

    @Test
    void shouldNameEachViewByItsWorkAndItsCurrentPracticeWithOrWithoutAGroup() {
        var at = WINDOW.since().plusSeconds(10);
        var reviewId = UUID.randomUUID();
        var grouped = grouped(
                ReviewTestData.view(11L, reviewId, at, new ItemKind("scm.issue"), ResultOutcome.NOT_MET),
                new PracticeGroupFacts("craft", "Craft", null, null, null));
        var ungrouped = ReviewTestData.view(
                12L, UUID.randomUUID(), at.plusSeconds(1), new ItemKind("scm.pull_request"), ResultOutcome.MET);

        assertThat(ProfileChangeQuery.evidence(grouped))
                .isEqualTo(new ProfileEvidence(
                        new Work(
                                new ItemKind("scm.issue"),
                                11L,
                                reviewId,
                                grouped.result().id(),
                                at),
                        "test-practice",
                        grouped.practice().current().name(),
                        "craft",
                        "Craft"));
        // A practice outside every group names no group.
        assertThat(ProfileChangeQuery.evidence(ungrouped))
                .extracting(ProfileEvidence::groupSlug, ProfileEvidence::groupName)
                .containsExactly(null, null);
    }

    @Test
    void shouldNameEachNewCardAfterItsFirstEvidenceAndCiteItsWorkNewestFirst() {
        var grouped = UUID.randomUUID();
        var ungrouped = UUID.randomUUID();
        var groupedRun = UUID.randomUUID();
        var ungroupedRun = UUID.randomUUID();
        var older = new Work(new ItemKind("scm.issue"), 11L, UUID.randomUUID(), UUID.randomUUID(), WINDOW.since());
        var newer = new Work(
                new ItemKind("scm.pull_request"),
                12L,
                UUID.randomUUID(),
                UUID.randomUUID(),
                WINDOW.since().plusSeconds(60));
        var alone = new Work(new ItemKind("scm.issue"), 13L, UUID.randomUUID(), UUID.randomUUID(), WINDOW.until());
        var evidenceByFeedback = new LinkedHashMap<UUID, List<ProfileEvidence>>();
        evidenceByFeedback.put(
                grouped,
                List.of(
                        new ProfileEvidence(older, "tests", "Tests", "craft", "Craft"),
                        new ProfileEvidence(newer, "reviews", "Reviews", "flow", "Flow")));
        evidenceByFeedback.put(ungrouped, List.of(new ProfileEvidence(alone, "solo", "Solo", null, null)));
        var reviewedAt = new LinkedHashMap<UUID, Instant>();
        reviewedAt.put(groupedRun, WINDOW.since().plusSeconds(120));
        reviewedAt.put(ungroupedRun, WINDOW.until());
        var facts = new Facts(
                List.of(new RecentFeedback(grouped, groupedRun), new RecentFeedback(ungrouped, ungroupedRun)),
                reviewedAt,
                evidenceByFeedback,
                Map.of(),
                Map.of(),
                Set.of(),
                Map.of());
        var issue = mock(ItemRefDTO.class);
        var pull = mock(ItemRefDTO.class);

        assertThat(ProfileChangeQuery.feedbackChanges(facts, WINDOW, Map.of(11L, issue, 12L, pull)))
                .extracting(
                        ProfileChangeDTO::type,
                        ProfileChangeDTO::feedbackId,
                        ProfileChangeDTO::practiceSlug,
                        ProfileChangeDTO::practiceName,
                        ProfileChangeDTO::groupSlug,
                        ProfileChangeDTO::groupName,
                        ProfileChangeDTO::evidence)
                .containsExactly(
                        // The first evidence names the practice; the work cites every piece, newest first.
                        tuple(
                                ProfileChangeType.FEEDBACK_NEW,
                                grouped,
                                "tests",
                                "Tests",
                                "craft",
                                "Craft",
                                List.of(pull, issue)),
                        // A card whose work is not a target cites no work, and a missing group stays empty.
                        tuple(ProfileChangeType.FEEDBACK_NEW, ungrouped, "solo", "Solo", null, null, List.of()));
    }

    private Facts facts(
            List<UUID> recent,
            Map<UUID, WorkResolution> atTheEnd,
            Map<UUID, WorkResolution> atTheStart,
            Set<UUID> addressed,
            Map<UUID, Closure> closures) {
        var evidenceByFeedback = new LinkedHashMap<UUID, List<ProfileEvidence>>();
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
        return new Work(new ItemKind("scm.issue"), 11L, UUID.randomUUID(), UUID.randomUUID(), at);
    }

    private static ResultView grouped(ResultView view, PracticeGroupFacts group) {
        PracticeFacts practice = view.practice();
        return new ResultView(
                view.result(),
                new PracticeFacts(
                        practice.workspaceId(),
                        practice.id(),
                        practice.slug(),
                        practice.kind(),
                        practice.position(),
                        group,
                        practice.current()),
                view.version(),
                view.review(),
                view.item(),
                view.freshness(),
                view.sealedFeedbackMode());
    }
}
