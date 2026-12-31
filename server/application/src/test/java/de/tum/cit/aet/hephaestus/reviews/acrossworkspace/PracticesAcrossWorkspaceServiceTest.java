package de.tum.cit.aet.hephaestus.reviews.acrossworkspace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackMode;
import de.tum.cit.aet.hephaestus.practices.contract.ReviewedByKind;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewPracticeQueries;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewPracticeQueries.PracticeFacts;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewPracticeQueries.PracticeGroupFacts;
import de.tum.cit.aet.hephaestus.practices.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.practices.version.PracticeDefinition;
import de.tum.cit.aet.hephaestus.practices.version.ReviewedBy;
import de.tum.cit.aet.hephaestus.reviews.acrossworkspace.WorkspaceSplits.Verdict;
import de.tum.cit.aet.hephaestus.reviews.acrossworkspace.dto.WorkspaceGroupSplitDTO;
import de.tum.cit.aet.hephaestus.reviews.acrossworkspace.dto.WorkspacePracticeSplitDTO;
import de.tum.cit.aet.hephaestus.reviews.acrossworkspace.dto.WorkspaceSplitPartDTO;
import de.tum.cit.aet.hephaestus.reviews.model.EvidenceVersion;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.model.ResultFacts;
import de.tum.cit.aet.hephaestus.reviews.profile.ProfileFeedbackFacts;
import de.tum.cit.aet.hephaestus.reviews.result.Freshness;
import de.tum.cit.aet.hephaestus.reviews.result.PracticeGroupStandingService;
import de.tum.cit.aet.hephaestus.reviews.result.PracticeStandingService;
import de.tum.cit.aet.hephaestus.reviews.result.QuotesInText;
import de.tum.cit.aet.hephaestus.reviews.result.ResultRepository;
import de.tum.cit.aet.hephaestus.reviews.result.ResultTestFixtures;
import de.tum.cit.aet.hephaestus.reviews.result.ResultView;
import de.tum.cit.aet.hephaestus.reviews.result.ResultViewQuery;
import de.tum.cit.aet.hephaestus.reviews.result.ResultVisibilityPolicy;
import de.tum.cit.aet.hephaestus.reviews.result.StandingScale;
import de.tum.cit.aet.hephaestus.reviews.result.trend.PracticeTrendService;
import de.tum.cit.aet.hephaestus.reviews.result.trend.TrendProperties;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewTestData;
import de.tum.cit.aet.hephaestus.reviews.spi.CurrentDeveloperLookup;
import de.tum.cit.aet.hephaestus.reviews.spi.EvidenceAuthorization;
import de.tum.cit.aet.hephaestus.reviews.spi.PracticeStanding;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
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
    private final ReviewPracticeQueries practices = mock(ReviewPracticeQueries.class);
    private final Removals removals = mock(Removals.class);
    private final ProfileFeedbackFacts feedback = mock(ProfileFeedbackFacts.class);
    private final EvidenceAuthorization evidence = mock(EvidenceAuthorization.class);
    private final PracticeTrendService trends = new PracticeTrendService(new TrendProperties(), clock);
    private final PracticeStandingService standings = new PracticeStandingService(
            views,
            new JsonMapper(),
            results,
            currentDeveloper,
            visibility,
            practices,
            trends,
            clock,
            mock(QuotesInText.class));
    private final PracticeGroupStandingService groupStandings =
            new PracticeGroupStandingService(standings, trends, clock, practices);
    private final PracticesAcrossWorkspaceService service = new PracticesAcrossWorkspaceService(
            standings,
            groupStandings,
            practices,
            results,
            removals,
            currentDeveloper,
            feedback,
            evidence,
            trends,
            clock);
    private final WorkspaceContext context =
            new WorkspaceContext(1L, "test-ws", "Test", AccountType.ORG, null, Set.of(WorkspaceRole.MEMBER));

    private final PracticeGroupFacts group = group("review-ready-work");
    private final PracticeGroupFacts peopleOnly = group("people-only");
    private final PracticeFacts reviewed = practice(1, "describe-the-change", group, 0, ReviewedByKind.HEPHAESTUS);
    private final PracticeFacts off = practice(2, "small-changes", group, 1, ReviewedByKind.HEPHAESTUS);
    private final PracticeFacts nobody = practice(3, "pair-on-it", group, 2, ReviewedByKind.NOBODY);
    private final PracticeFacts unreviewed = practice(4, "talk-it-through", peopleOnly, 0, ReviewedByKind.NOBODY);

    @BeforeEach
    void setUp() {
        when(visibility.asOneRead(anyLong(), any()))
                .thenAnswer(i -> i.<Supplier<?>>getArgument(1).get());
        when(practices.inUse(1L)).thenReturn(List.of(reviewed, off, nobody, unreviewed));
        when(practices.shownGroups(1L)).thenReturn(List.of(group, peopleOnly));
        when(currentDeveloper.currentDeveloperId()).thenReturn(Optional.of(READER));
        when(results.developersSince(eq(1L), any(Instant.class))).thenAnswer(i -> {
            Instant since = i.getArgument(1);
            return data.stream()
                    .filter(v -> !v.result().recordedAt().isBefore(since))
                    .map(v -> v.result().about().accountId())
                    .distinct()
                    .toList();
        });
        when(results.forDevelopersSince(eq(1L), anyCollection(), any(Instant.class), anyBoolean()))
                .thenAnswer(i -> {
                    Collection<Long> developers = i.getArgument(1);
                    Instant since = i.getArgument(2);
                    return data.stream()
                            .map(ResultView::result)
                            .filter(r -> developers.contains(r.about().accountId())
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
        when(removals.removedAccounts(anyCollection())).thenReturn(Set.of());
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
                .containsExactly(group.slug());
        var row = overview.groups().getFirst();
        assertThat(row.practices())
                .extracting(WorkspacePracticeSplitDTO::practiceSlug)
                .containsExactly(reviewed.slug(), off.slug());
        var first = row.practices().getFirst();
        assertThat(first.split().parts())
                .extracting(WorkspaceSplitPartDTO::standing, WorkspaceSplitPartDTO::people)
                .containsExactly(tuple(Verdict.DEVELOPING, 0), tuple(Verdict.MIXED, 2), tuple(Verdict.STRENGTH, 1));
        assertThat(first.split().people()).isEqualTo(3);

        var profile = standings.getStandingSnapshots(1L, READER, List.of(now)).getFirst();
        var reviewedProfile = Objects.requireNonNull(profile.practices().get(reviewed.slug()));
        var offProfile = Objects.requireNonNull(profile.practices().get(off.slug()));
        assertThat(first.yourStanding()).isEqualTo(reviewedProfile.dto().standing());
        var offStanding = offProfile.dto().standing();
        assertThat(StandingScale.isVerdict(offStanding)).isTrue();
        assertThat(row.practices().get(1).yourStanding()).isEqualTo(offStanding);
        assertThat(row.practices().get(1).split().noneYet()).isEqualTo(2);
        assertThat(row.yourStanding())
                .isEqualTo(groupStandings
                        .summarize(List.of(group), profile)
                        .getFirst()
                        .standing());
        assertThat(row.split().people()).isEqualTo(3);

        // Counted: everyone whose work was reviewed, the hidden member too. Hiding is a display choice of staff.
        assertThat(overview.openFeedback().yours()).isEqualTo(2);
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
        assertThat(row.split().people()).isEqualTo(1);
    }

    @Test
    void shouldShowEmptySplitsWhenNobodyHasAStanding() {
        var overview = service.read(context);

        var row = overview.groups().getFirst();
        assertThat(row.split().people()).isZero();
        assertThat(row.yourStanding()).isNull();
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

        assertThat(recent.peopleWithAStandingInWindow()).isEqualTo(1);
        assertThat(recent.reviewedWork().middle()).isNull();
        assertThat(quarter.peopleWithAStandingInWindow()).isEqualTo(6);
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
        result(reviewed, QUIET, 2, 5, ResultOutcome.MET);
        result(reviewed, STEADY, 3, 5, ResultOutcome.MET);
        result(reviewed, CAREFUL, 4, 5, ResultOutcome.MET);
        result(reviewed, THOROUGH, 5, 5, ResultOutcome.MET);
        result(reviewed, PROLIFIC, 10, 5, ResultOutcome.MET, FeedbackMode.OFF);

        var tiles = service.readTiles(context, PracticesAcrossWorkspaceWindow.DAYS_30);

        assertThat(tiles.peopleWithAStandingInWindow()).isEqualTo(5);
        var prolific =
                standings.getStandingSnapshots(1L, PROLIFIC, List.of(now)).getFirst();
        assertThat(Objects.requireNonNull(prolific.practices().get(reviewed.slug()))
                        .dto()
                        .standing())
                .isEqualTo(PracticeStanding.NOT_OBSERVED);
    }

    @Test
    void shouldSayStandingsRestOnEarlierReviewsWhenOneDeveloperHasThem() {
        result(reviewed, QUIET, 20, 5, ResultOutcome.MET);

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
        PracticeGroupFacts hidden = group("hidden-group");
        PracticeFacts hiddenPractice = practice(5, "hidden-practice", hidden, 0, ReviewedByKind.HEPHAESTUS);
        when(practices.inUse(1L)).thenReturn(List.of(reviewed, off, nobody, unreviewed, hiddenPractice));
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
        assertThat(overview.groups().getFirst().split().people()).isEqualTo(6);
        assertThat(tiles.peopleWithAStandingInWindow()).isEqualTo(6);
    }

    private static Set<UUID> ids(Collection<ResultFacts> rows) {
        return rows.stream().map(ResultFacts::id).collect(Collectors.toSet());
    }

    private void result(PracticeFacts practice, long developer, long item, int daysAgo, ResultOutcome outcome) {
        result(practice, developer, item, daysAgo, outcome, null);
    }

    private void result(
            PracticeFacts practice,
            long developer,
            long item,
            int daysAgo,
            ResultOutcome outcome,
            @Nullable FeedbackMode sealedFeedbackMode) {
        result(practice, developer, item, daysAgo, outcome, sealedFeedbackMode, false);
    }

    private void result(
            PracticeFacts practice,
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
                .practiceId(practice.id())
                .practiceVersionId(practice.current().id())
                .itemId(recorded.itemId())
                .revision(recorded.revision())
                .aboutAccountId(developer)
                .aboutRole("AUTHOR")
                .outcome(recorded.outcome())
                .recordedAt(recorded.recordedAt())
                .evidenceVersion(earlierReview ? EvidenceVersion.MIGRATED : EvidenceVersion.CAPTURED)
                .build();
        data.add(new ResultView(
                row.facts(),
                practice,
                practice.current(),
                base.review(),
                base.item(),
                ResultTestFixtures.fixedFreshness(Freshness.current(null)),
                sealedFeedbackMode));
    }

    private static PracticeGroupFacts group(String slug) {
        return new PracticeGroupFacts(slug, slug, null, null, null);
    }

    private static PracticeFacts practice(
            long id, String slug, PracticeGroupFacts group, int position, ReviewedByKind by) {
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
                        definition.lineNotes(),
                        definition.guidance()));
        return new PracticeFacts(1, id, slug, practice.kind(), position, group, practice.current(), false, null);
    }
}
