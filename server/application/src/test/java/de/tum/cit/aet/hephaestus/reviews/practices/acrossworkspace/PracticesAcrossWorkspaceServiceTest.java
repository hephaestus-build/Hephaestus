package de.tum.cit.aet.hephaestus.reviews.practices.acrossworkspace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonProcessingSuppression;
import de.tum.cit.aet.hephaestus.mentor.practices.feedback.page.PracticePageFeedbackService;
import de.tum.cit.aet.hephaestus.practices.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.practices.PracticeDefinition;
import de.tum.cit.aet.hephaestus.practices.PracticeGroupService;
import de.tum.cit.aet.hephaestus.practices.PracticeRepository;
import de.tum.cit.aet.hephaestus.practices.ReviewedBy;
import de.tum.cit.aet.hephaestus.practices.model.Practice;
import de.tum.cit.aet.hephaestus.practices.model.PracticeGroup;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewedByKind;
import de.tum.cit.aet.hephaestus.reviews.practices.acrossworkspace.WorkspaceSplits.Verdict;
import de.tum.cit.aet.hephaestus.reviews.practices.acrossworkspace.dto.WorkspaceGroupSplitDTO;
import de.tum.cit.aet.hephaestus.reviews.practices.acrossworkspace.dto.WorkspacePracticeSplitDTO;
import de.tum.cit.aet.hephaestus.reviews.practices.acrossworkspace.dto.WorkspaceSplitPartDTO;
import de.tum.cit.aet.hephaestus.reviews.practices.model.Result;
import de.tum.cit.aet.hephaestus.reviews.practices.model.ResultFacts;
import de.tum.cit.aet.hephaestus.reviews.practices.result.Freshness;
import de.tum.cit.aet.hephaestus.reviews.practices.result.PracticeGroupStandingService;
import de.tum.cit.aet.hephaestus.reviews.practices.result.PracticeStandingService;
import de.tum.cit.aet.hephaestus.reviews.practices.result.ResultRepository;
import de.tum.cit.aet.hephaestus.reviews.practices.result.ResultTestFixtures;
import de.tum.cit.aet.hephaestus.reviews.practices.result.ResultView;
import de.tum.cit.aet.hephaestus.reviews.practices.result.ResultViewQuery;
import de.tum.cit.aet.hephaestus.reviews.practices.result.ResultVisibilityPolicy;
import de.tum.cit.aet.hephaestus.reviews.practices.result.StandingScale;
import de.tum.cit.aet.hephaestus.reviews.practices.result.trend.PracticeTrendService;
import de.tum.cit.aet.hephaestus.reviews.practices.result.trend.TrendProperties;
import de.tum.cit.aet.hephaestus.reviews.practices.review.ReviewTestData;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.CurrentDeveloperLookup;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.EvidenceAuthorization;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.PracticeStanding;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.ItemKind;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.practices.spi.FeedbackMode;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/**
 * The page over the real standing reader and group summary. Only persistence, membership, source authorization and
 * open-feedback counting are stubbed: the fences themselves are covered by ResultSourceAuthorizationTest,
 * ResultVisibilityPolicyTest and MigratedHistoryReadIntegrationTest.
 */
@Tag("unit")
class PracticesAcrossWorkspaceServiceTest {
    private static final long READER = 7L;
    private static final long PROLIFIC = 8L;
    private static final long QUIET = 9L;
    private static final long HIDDEN = 10L;
    private static final long STEADY = 11L;
    private static final long CAREFUL = 12L;
    private static final long THOROUGH = 13L;

    private final Instant now = Instant.parse("2026-10-20T10:00:00Z");
    private final Clock clock = Clock.fixed(now, ZoneOffset.UTC);
    private final List<ResultView> data = new ArrayList<>();

    private final ResultViewQuery views = mock(ResultViewQuery.class);
    private final ResultRepository results = mock(ResultRepository.class);
    private final CurrentDeveloperLookup currentDeveloper = mock(CurrentDeveloperLookup.class);
    private final ResultVisibilityPolicy visibility = mock(ResultVisibilityPolicy.class);
    private final PracticeRepository practices = mock(PracticeRepository.class);
    private final PracticeGroupService groups = mock(PracticeGroupService.class);
    private final PersonProcessingSuppression suppression = mock(PersonProcessingSuppression.class);
    private final PracticePageFeedbackService feedback = mock(PracticePageFeedbackService.class);
    private final EvidenceAuthorization evidence = mock(EvidenceAuthorization.class);
    private final PracticeTrendService trends = new PracticeTrendService(new TrendProperties(), clock);
    private final PracticeStandingService standings = new PracticeStandingService(
            views, new JsonMapper(), results, currentDeveloper, visibility, practices, trends, clock);
    private final PracticeGroupStandingService groupStandings =
            new PracticeGroupStandingService(standings, trends, clock);
    private final PracticesAcrossWorkspaceService service = new PracticesAcrossWorkspaceService(
            standings,
            groupStandings,
            groups,
            results,
            suppression,
            currentDeveloper,
            feedback,
            evidence,
            trends,
            clock);
    private final WorkspaceContext context =
            new WorkspaceContext(1L, "test-ws", "Test", AccountType.ORG, null, Set.of(WorkspaceRole.MEMBER));

    private final PracticeGroup group = group("review-ready-work", 0);
    private final PracticeGroup peopleOnly = group("people-only", 1);
    private final Practice reviewed = practice(1, "describe-the-change", group, 0, ReviewedByKind.HEPHAESTUS);
    private final Practice off = practice(2, "small-changes", group, 1, ReviewedByKind.HEPHAESTUS);
    private final Practice nobody = practice(3, "pair-on-it", group, 2, ReviewedByKind.NOBODY);
    private final Practice unreviewed = practice(4, "talk-it-through", peopleOnly, 0, ReviewedByKind.NOBODY);

    @BeforeEach
    void setUp() {
        when(visibility.asOneRead(anyLong(), any()))
                .thenAnswer(i -> i.<Supplier<?>>getArgument(1).get());
        off.setFeedbackMode(FeedbackMode.OFF);
        when(practices.findByWorkspaceId(1L)).thenReturn(List.of(reviewed, off, nobody, unreviewed));
        when(groups.listGroups(context, true)).thenReturn(List.of(group, peopleOnly));
        when(currentDeveloper.currentDeveloperId()).thenReturn(Optional.of(READER));
        when(results.developersSince(eq(1L), any(Instant.class))).thenAnswer(i -> {
            Instant since = i.getArgument(1);
            return data.stream()
                    .filter(v -> !v.result().recordedAt().isBefore(since))
                    .map(v -> v.result().developerId())
                    .distinct()
                    .toList();
        });
        when(results.forDevelopersSince(eq(1L), anyCollection(), any(Instant.class), anyBoolean(), anyBoolean()))
                .thenAnswer(i -> {
                    Collection<Long> developers = i.getArgument(1);
                    Instant since = i.getArgument(2);
                    return data.stream()
                            .map(ResultView::result)
                            .filter(r -> developers.contains(r.developerId())
                                    && !r.recordedAt().isBefore(since))
                            .toList();
                });
        when(views.viewsOnDemand(eq(1L), anyCollection())).thenAnswer(i -> {
            Collection<ResultFacts> rows = i.getArgument(1);
            var ids = rows.stream().map(ResultFacts::id).toList();
            return data.stream().filter(v -> ids.contains(v.result().id())).toList();
        });
        when(visibility.permitsStandingAt(eq(1L), anyCollection(), any())).thenAnswer(i -> ids(i.getArgument(1)));
        when(visibility.permitsAt(eq(1L), anyCollection(), any(), any())).thenAnswer(i -> ids(i.getArgument(1)));
        when(visibility.permitsHistory(eq(1L), anyCollection(), any())).thenAnswer(i -> ids(i.getArgument(1)));
        when(suppression.suppressedAccountIds(anyCollection())).thenReturn(Set.of());
        when(feedback.countOpen(eq(1L), anyCollection())).thenReturn(Map.of(READER, 2, QUIET, 1));
        when(evidence.asOneRead(anyLong(), any()))
                .thenAnswer(i -> i.<Supplier<?>>getArgument(1).get());
    }

    @Test
    void shouldCountEachDeveloperOnceAtTheirProfileStandingWhenOneHasMuchMoreWork() {
        result(reviewed, READER, 1, 5, ResultOutcome.NOT_MET);
        result(off, READER, 1, 5, ResultOutcome.MET);
        for (int item = 10; item < 16; item++) result(reviewed, PROLIFIC, item, 20 + item, ResultOutcome.MET);
        result(reviewed, HIDDEN, 30, 5, ResultOutcome.NOT_MET);

        var overview = service.read(context);

        assertThat(overview.groups())
                .extracting(WorkspaceGroupSplitDTO::groupSlug)
                .containsExactly(group.getSlug());
        var row = overview.groups().getFirst();
        assertThat(row.practices())
                .extracting(WorkspacePracticeSplitDTO::practiceSlug)
                .containsExactly(reviewed.getSlug(), off.getSlug());
        var first = row.practices().getFirst();
        assertThat(first.split().parts())
                .extracting(WorkspaceSplitPartDTO::standing, WorkspaceSplitPartDTO::people)
                .as("two developers are too few to show how they split")
                .containsExactly(
                        tuple(Verdict.DEVELOPING, null), tuple(Verdict.MIXED, null), tuple(Verdict.STRENGTH, null));
        assertThat(first.split().people()).isNull();

        var profile = standings.getStandingSnapshots(1L, READER, List.of(now)).getFirst();
        var reviewedProfile = Objects.requireNonNull(profile.practices().get(reviewed.getSlug()));
        var offProfile = Objects.requireNonNull(profile.practices().get(off.getSlug()));
        assertThat(first.yourStanding()).isEqualTo(reviewedProfile.dto().standing());
        var offStanding = offProfile.dto().standing();
        assertThat(StandingScale.isVerdict(offStanding)).isTrue();
        assertThat(row.practices().get(1).yourStanding()).isEqualTo(offStanding);
        assertThat(row.practices().get(1).split().noneYet()).isNull();
        assertThat(row.yourStanding())
                .isEqualTo(groupStandings
                        .summarize(List.of(group), profile)
                        .getFirst()
                        .standing());
        assertThat(row.split().people()).isNull();

        // Counted: everyone whose work was reviewed, the hidden member too. Hiding is a display choice of staff.
        assertThat(overview.openFeedback().yours()).isEqualTo(2);
        // Two others besides the reader are too few for a typical range.
        assertThat(overview.openFeedback().middle()).isNull();
        assertThat(overview.includesEarlierReviews()).isFalse();
    }

    @Test
    void shouldLeaveTheReaderUnmarkedWhenTheReaderIsNotCounted() {
        result(reviewed, PROLIFIC, 10, 5, ResultOutcome.MET);
        when(currentDeveloper.currentDeveloperId()).thenReturn(Optional.of(HIDDEN));

        var row = service.read(context).groups().getFirst();

        assertThat(row.yourStanding()).isNull();
        assertThat(row.yourBasis()).isNull();
        assertThat(row.practices())
                .allSatisfy(practice -> assertThat(practice.yourStanding()).isNull());
        assertThat(row.split().people()).isNull();
    }

    @Test
    void shouldShowEmptySplitsWhenNobodyHasAStanding() {
        var overview = service.read(context);

        var row = overview.groups().getFirst();
        assertThat(row.split().people()).hasToString("0");
        assertThat(row.split().noneYet()).hasToString("0");
        assertThat(row.yourStanding()).isNull();
        // Two others besides the reader are too few for a typical range.
        assertThat(overview.openFeedback().middle()).isNull();
    }

    @Test
    void shouldReadTheTilesOverTheWindowRatherThanTheLastNinetyDays() {
        result(reviewed, READER, 1, 5, ResultOutcome.MET);
        result(reviewed, PROLIFIC, 10, 60, ResultOutcome.MET);
        result(reviewed, QUIET, 11, 70, ResultOutcome.MET);
        result(reviewed, STEADY, 12, 80, ResultOutcome.MET);
        result(reviewed, STEADY, 13, 85, ResultOutcome.MET);
        result(reviewed, CAREFUL, 14, 70, ResultOutcome.MET);
        result(reviewed, CAREFUL, 15, 75, ResultOutcome.MET);
        result(reviewed, THOROUGH, 16, 70, ResultOutcome.MET);
        result(reviewed, THOROUGH, 17, 75, ResultOutcome.MET);
        result(reviewed, THOROUGH, 18, 80, ResultOutcome.MET);

        var recent = service.readTiles(context, PracticesAcrossWorkspaceWindow.DAYS_30);
        var quarter = service.readTiles(context, PracticesAcrossWorkspaceWindow.DAYS_90);

        // One developer in the last 30 days is too few to count or to give a typical range.
        assertThat(recent.peopleWithAStandingInWindow()).isNull();
        assertThat(recent.reviewedWork().middle()).isNull();
        // Over 90 days, five developers besides the reader give one, and six with a standing show as a count.
        assertThat(quarter.peopleWithAStandingInWindow()).hasToString("6");
        assertThat(quarter.reviewedWork().middle()).isNotNull();
        assertThat(quarter.yourPractices()).isEqualTo(2);
        assertThat(quarter.practicesGoingWell().yours()).isEqualTo((int)
                standings.getStandingSnapshots(1L, READER, List.of(now)).getFirst().practices().values().stream()
                        .filter(practice -> practice.dto().standing() == PracticeStanding.STRENGTH)
                        .count());
    }

    @Test
    void shouldNotCountADeveloperWhoseOnlyObservationsWereSealedInFeedbackModeOff() {
        result(reviewed, READER, 1, 5, ResultOutcome.MET);
        // Four more counted developers keep the count at 5 or more, which the page shows.
        result(reviewed, QUIET, 2, 5, ResultOutcome.MET);
        result(reviewed, STEADY, 3, 5, ResultOutcome.MET);
        result(reviewed, CAREFUL, 4, 5, ResultOutcome.MET);
        result(reviewed, THOROUGH, 5, 5, ResultOutcome.MET);
        result(reviewed, PROLIFIC, 10, 5, ResultOutcome.MET, FeedbackMode.OFF);

        var tiles = service.readTiles(context, PracticesAcrossWorkspaceWindow.DAYS_30);

        assertThat(tiles.peopleWithAStandingInWindow()).hasToString("5");
        var prolific =
                standings.getStandingSnapshots(1L, PROLIFIC, List.of(now)).getFirst();
        assertThat(Objects.requireNonNull(prolific.practices().get(reviewed.getSlug()))
                        .dto()
                        .standing())
                .isEqualTo(PracticeStanding.NOT_OBSERVED);
    }

    @Test
    void shouldSayStandingsRestOnEarlierReviewsOnlyWhenFiveDevelopersHaveThem() {
        List<Long> earlier = List.of(READER, QUIET, PROLIFIC, STEADY);
        for (int index = 0; index < earlier.size(); index++) {
            result(reviewed, earlier.get(index), 20 + index, 5, ResultOutcome.MET, null, true);
        }

        // Four developers on earlier reviews: saying so would describe a group small enough to name.
        assertThat(service.read(context).includesEarlierReviews()).isFalse();

        result(reviewed, CAREFUL, 30, 5, ResultOutcome.MET, null, true);

        assertThat(service.read(context).includesEarlierReviews()).isTrue();
        assertThat(service.readTiles(context, PracticesAcrossWorkspaceWindow.DAYS_30)
                        .includesEarlierReviews())
                .isTrue();
    }

    /** Which groups the page shows is a display choice: it changes the rows, never who is counted. */
    @Test
    void shouldCountADeveloperWhoseOnlyVerdictSitsInAGroupThePageDoesNotShow() {
        PracticeGroup hidden = group("hidden-group", 2);
        Practice hiddenPractice = practice(5, "hidden-practice", hidden, 0, ReviewedByKind.HEPHAESTUS);
        when(practices.findByWorkspaceId(1L)).thenReturn(List.of(reviewed, off, nobody, unreviewed, hiddenPractice));
        List<Long> shown = List.of(READER, PROLIFIC, QUIET, STEADY, CAREFUL);
        for (int index = 0; index < shown.size(); index++) {
            result(reviewed, shown.get(index), 40 + index, 5, ResultOutcome.MET);
        }
        result(hiddenPractice, THOROUGH, 50, 5, ResultOutcome.MET);

        var overview = service.read(context);
        var tiles = service.readTiles(context, PracticesAcrossWorkspaceWindow.DAYS_30);

        assertThat(overview.groups())
                .extracting(WorkspaceGroupSplitDTO::groupSlug)
                .doesNotContain("hidden-group");
        assertThat(overview.groups().getFirst().split().people()).hasToString("6");
        assertThat(tiles.peopleWithAStandingInWindow()).hasToString("6");
    }

    private static Set<UUID> ids(Collection<ResultFacts> rows) {
        return rows.stream().map(ResultFacts::id).collect(Collectors.toSet());
    }

    private void result(Practice practice, long developer, long item, int daysAgo, ResultOutcome outcome) {
        result(practice, developer, item, daysAgo, outcome, null);
    }

    private void result(
            Practice practice,
            long developer,
            long item,
            int daysAgo,
            ResultOutcome outcome,
            @Nullable FeedbackMode sealedFeedbackMode) {
        result(practice, developer, item, daysAgo, outcome, sealedFeedbackMode, false);
    }

    private void result(
            Practice practice,
            long developer,
            long item,
            int daysAgo,
            ResultOutcome outcome,
            @Nullable FeedbackMode sealedFeedbackMode,
            boolean earlierReview) {
        var base = ReviewTestData.view(
                item,
                UUID.randomUUID(),
                now.minus(Duration.ofDays(daysAgo)),
                new ItemKind("scm.pull_request"),
                outcome);
        var recorded = base.result();
        var row = Result.builder()
                .id(recorded.id())
                .workspaceId(recorded.workspaceId())
                .reviewId(recorded.reviewId())
                .practiceId(practice.getId())
                .practiceVersionId(practice.getCurrentVersion().getId())
                .itemId(recorded.itemId())
                .itemVersion(recorded.itemVersion())
                .developerId(developer)
                .outcome(recorded.outcome())
                .severity(recorded.severity())
                .recordedAt(recorded.recordedAt())
                .evidenceVersion(earlierReview ? Result.MIGRATED_EVIDENCE_VERSION : Result.CAPTURED_EVIDENCE_VERSION)
                .build();
        data.add(new ResultView(
                row.facts(),
                practice,
                practice.getCurrentVersion(),
                base.review(),
                base.item(),
                ResultTestFixtures.fixedFreshness(Freshness.current(null)),
                sealedFeedbackMode));
    }

    private static PracticeGroup group(String slug, int position) {
        var group = new PracticeGroup();
        group.setSlug(slug);
        group.setName(slug);
        group.setPosition(position);
        return group;
    }

    private static Practice practice(long id, String slug, PracticeGroup group, int position, ReviewedByKind by) {
        var definition = DefinitionTestFixtures.definition();
        var practice = ReviewTestData.practice(
                1,
                id,
                slug,
                new PracticeDefinition(
                        definition.name(),
                        definition.reviewOn(),
                        definition.appliesWhen(),
                        definition.about(),
                        definition.reads(),
                        new ReviewedBy(by, null, List.of()),
                        definition.criteria(),
                        definition.script(),
                        definition.scan(),
                        definition.lineNotes(),
                        definition.guidance(),
                        null));
        practice.setGroup(group);
        practice.setPosition(position);
        return practice;
    }
}
