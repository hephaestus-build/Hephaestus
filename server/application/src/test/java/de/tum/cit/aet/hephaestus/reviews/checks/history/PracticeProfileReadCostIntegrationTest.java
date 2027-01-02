package de.tum.cit.aet.hephaestus.reviews.checks.history;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.identities.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.ai.models.spi.HistoryCustody;
import de.tum.cit.aet.hephaestus.context.access.scm.ScmItemSourceAccess;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.learning.contract.ReadNeed;
import de.tum.cit.aet.hephaestus.learning.practice.Practice;
import de.tum.cit.aet.hephaestus.learning.spi.PracticeKind;
import de.tum.cit.aet.hephaestus.learning.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.learning.version.PracticeDefinition;
import de.tum.cit.aet.hephaestus.learning.version.PracticeReadSource;
import de.tum.cit.aet.hephaestus.learning.version.PracticeReads;
import de.tum.cit.aet.hephaestus.learning.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.reviews.checks.CheckFeedQuery;
import de.tum.cit.aet.hephaestus.reviews.checks.model.ReviewCheck;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckSort;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.PracticeStanding;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.review.spi.Currentness;
import de.tum.cit.aet.hephaestus.reviews.runs.ProductItemQuery;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewAdmissionData;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.CheckQueryService;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.PracticeGroupStandingService;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.PracticeStandingService;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.history.OverviewWindow;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.history.PracticeProfileOverviewService;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.history.PracticeProfileReviewService;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.history.ProfileOverviewRepository;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.QueryPlans;
import de.tum.cit.aet.hephaestus.testconfig.SqlReadMeasurement;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * The reads behind the Practice profile page cost a fixed number of statements, however many checks the developer's
 * work has. Every row passes custody and source checks, so the whole authorization path runs with explicit provider
 * revisions for the synthetic work.
 */
class PracticeProfileReadCostIntegrationTest extends BaseIntegrationTest {
    @Autowired
    ReviewIntegrationData data;

    @Autowired
    SqlReadMeasurement reads;

    @Autowired
    PracticeProfileOverviewService overview;

    @Autowired
    ProfileOverviewRepository attempts;

    @Autowired
    QueryPlans plans;

    @Autowired
    PracticeStandingService standings;

    @Autowired
    PracticeGroupStandingService groupStandings;

    @Autowired
    PracticeProfileReviewService reviewList;

    @Autowired
    CheckQueryService checkList;

    @Autowired
    IdentityProviderRepository providers;

    @Autowired
    IdentityRepository identities;

    @Autowired
    @FixtureSql.Rows
    JdbcTemplate jdbc;

    @Autowired
    PlatformTransactionManager transactions;

    @Autowired
    JsonMapper json;

    @Autowired
    PracticeVersionService practiceVersions;

    @MockitoBean
    ScmItemSourceAccess source;

    Scenario scenario;

    List<Scenario> works;

    Map<Long, ReviewCheck> newestOnWork = new HashMap<>();

    int seeded;

    @MockitoSpyBean
    ProductItemQuery revisions;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        doReturn(Currentness.CURRENT).when(revisions).compareRevision(any(), any());
        scenario = data.scenario();
        works = List.of(scenario, onNewWork(), onNewWork());
        signInIdentity();
        inShownGroup();
        when(source.kinds()).thenReturn(Set.of(new ItemKind("github.pull_request")));
        when(source.permits(any(), any())).thenReturn(true);
        when(source.permits(any(), any(), any())).thenReturn(true);
        var developer = Jwt.withTokenValue("profile-read-cost")
                .header("alg", "none")
                .subject(String.valueOf(scenario.account().getId()))
                .build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(developer));
    }

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void shouldKeepTheSameStandingsAndChangesWhenAnAdminTriesThePractice(@Autowired ReviewAdmissionData admissions) {
        seed(2 * works.size());
        var context = WorkspaceContext.fromWorkspace(scenario.workspace(), Set.of(), null);
        long workspace = scenario.workspace().getId();
        var before = standings.getStandings(workspace);
        var page = overview.getOverview(context);
        assertThat(before).isNotEmpty();
        assertThat(page.latestReview()).isNotNull();

        for (String state : List.of("QUEUED", "PARTIAL", "COMPLETE")) {
            var trial = admissions.pending(
                    scenario, Instant.now(), scenario.account().getId(), "trial-" + state, ReviewOrigin.TRIAL);
            jdbc.update("""
                UPDATE review SET status=?, completed_at=CASE WHEN ?='QUEUED' THEN NULL ELSE now() END,
                    stop_reason=CASE WHEN ?='PARTIAL' THEN 'CHECK_WITHHELD' END
                WHERE workspace_id=? AND id=?
                """, state, state, state, workspace, trial.review().getId());
        }

        assertThat(standings.getStandings(workspace)).isEqualTo(before);
        var after = overview.getOverview(context);
        assertThat(after.latestReview()).isEqualTo(page.latestReview());
        assertThat(after.changes()).isEqualTo(page.changes());
        assertThat(after.reviewedItems()).isEqualTo(page.reviewedItems());
        assertThat(after.activeReview()).isEqualTo(page.activeReview());
        assertThat(after.finishedWithoutChecks()).isEqualTo(page.finishedWithoutChecks());
    }

    @Test
    void shouldKeepEachProfileReadAtAFixedStatementCountWhenMoreResultsArriveOnTheSameWork() {
        seed(2 * works.size());
        var few = costs();
        seed(4 * works.size());
        var many = costs();

        assertThat(many).isEqualTo(few);
    }

    /**
     * Reading whether a check's sources are current reads the work behind it from the mirror. A standing quotes at
     * most five problems and three strengths of a practice, so it reads the work behind those, not behind every check
     * of its look-back. Each piece of work here holds one check, so a read of every check would ask about all 24.
     */
    @Test
    void shouldReadTheWorkBehindOnlyTheResultsAStandingCouldQuote() {
        works = IntStream.range(0, 24).mapToObj(index -> onNewWork()).toList();
        seed(works.size());

        var asked = workReads();
        // A standing quotes at most eight checks of the one practice.
        assertThat(asked.get("standings")).isPositive().isLessThanOrEqualTo(8);
        assertThat(asked.get("group standings")).isPositive().isLessThanOrEqualTo(8);
        // The overview reads two such snapshots. It also asks whether later work resolved each piece of feedback,
        // which needs current proof of every later check of its practice, once for each edge of the window.
        assertThat(asked.get("overview")).isPositive().isLessThanOrEqualTo(2L * works.size() + 2 * 8);
    }

    /**
     * The review list narrows and pages the developer's whole history, but shows whether a check's sources are current
     * only for the reviews on the page. Each piece of work here holds one check of its own review, so a read of every
     * check would ask about all 24.
     */
    @Test
    void shouldReadTheWorkBehindOnlyTheReviewsOnTheListPage() {
        works = IntStream.range(0, 24).mapToObj(index -> onNewWork()).toList();
        seed(works.size());

        assertThat(workReads().get("reviews")).isPositive().isLessThanOrEqualTo(5);
    }

    /**
     * Practices declare different sources, and a reader answers each source on its own. A standing that quotes the
     * checks of three practices on each piece of work therefore reads each piece once, for all their sources, rather
     * than once for each practice's set of them.
     */
    @Test
    void shouldReadEachPieceOfWorkOnceWhenThePracticesQuotedOnItReadDifferentSources() {
        var at = Instant.now().minus(1, ChronoUnit.HOURS);
        var diff = "scm.pull-request.diff";
        var core = "scm.pull-request.core";
        var sources = List.of(List.of(diff), List.of(diff, core), List.of(diff, core, "scm.pull-request.checks"));
        for (int index = 0; index < sources.size(); index++) {
            var practice = practiceReading("reads-sources-" + index, sources.get(index));
            for (var work : works)
                withCustody(data.check(
                        new Scenario(scenario.workspace(), scenario.account(), practice, work.item()),
                        CheckOutcome.MET,
                        at.plusSeconds(index)));
        }

        clearInvocations(revisions);
        long started = System.nanoTime();
        var read = standings.getStandings(scenario.workspace().getId());
        var elapsed = Duration.ofNanos(System.nanoTime() - started);

        assertThat(read)
                .filteredOn(standing -> standing.slug().startsWith("reads-sources-"))
                .hasSize(sources.size())
                .allSatisfy(standing -> assertThat(standing.strengths()).hasSize(works.size()));
        assertThat(revisionReads()).isEqualTo(works.size());
        assertThat(elapsed).isLessThan(Duration.ofSeconds(5));
    }

    /**
     * The overview asks whether the same work is current several times: for the quotes at each edge of its window, and
     * for the later work that may close each card, at each edge. One read reads each piece of work once for all of
     * them. Every review here is one the work occasioned, so later work can close a card.
     */
    @Test
    void shouldReadEachPieceOfWorkOnceForTheWholeOverview() {
        works = IntStream.range(0, 6).mapToObj(index -> onNewWork()).toList();
        seed(2 * works.size());
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            jdbc.execute("SET LOCAL session_replication_role=replica");
            jdbc.update(
                    "UPDATE review SET origin='EVENT', requested_by_id=NULL WHERE workspace_id=?",
                    scenario.workspace().getId());
        });
        var context = WorkspaceContext.fromWorkspace(scenario.workspace(), Set.of(), null);

        clearInvocations(revisions);
        long started = System.nanoTime();
        var read = overview.getOverview(context);
        var elapsed = Duration.ofNanos(System.nanoTime() - started);

        assertThat(read.latestReview()).isNotNull();
        assertThat(revisionReads()).isPositive().isLessThanOrEqualTo(works.size());
        assertThat(elapsed).isLessThan(Duration.ofSeconds(5));
    }

    /**
     * A replaced check is out of date whatever its work holds now, so reading whether it is current reads no work
     * for it. Oldest first, the list's page holds only checks that a later review of their work replaced.
     */
    @Test
    void shouldReadNoWorkForTheReplacedResultsOnTheReviewListPage() {
        works = IntStream.range(0, 12).mapToObj(index -> onNewWork()).toList();
        seed(2 * works.size());
        var context = WorkspaceContext.fromWorkspace(scenario.workspace(), Set.of(), null);

        clearInvocations(revisions);
        long started = System.nanoTime();
        var page =
                reviewList.list(context, new OwnReviewFilter(null, null, null, null, null, true), PageRequest.of(0, 5));
        var elapsed = Duration.ofNanos(System.nanoTime() - started);

        assertThat(page.getContent())
                .hasSize(5)
                .allSatisfy(review -> assertThat(review.checks())
                        .allSatisfy(check -> assertThat(check.currentness()).isEqualTo(Currentness.STALE)));
        assertThat(revisionReads()).isZero();
        assertThat(elapsed).isLessThan(Duration.ofSeconds(5));
    }

    @Test
    void shouldBoundTheFinishedAttemptIndexReadByWorkspaceAndReviewOrder() {
        var ws = scenario.workspace().getId();
        long reader = Objects.requireNonNull(scenario.account().getId());
        var since = Instant.now().minus(OverviewWindow.LOOKBACK);
        // Give the planner enough history to distinguish the time range from the other workspace indexes.
        var owner = PostgreSQLTestContainer.ownerJdbc();
        owner.update("""
            INSERT INTO review(id,workspace_id,item_id,item_kind,origin,status,ordered_at,completed_at,version_kind,audience)
            SELECT gen_random_uuid(),?,?,(SELECT kind FROM item WHERE id=? AND workspace_id=?),'REQUEST','COMPLETE',now() - n * interval '1 day',
                   now() - n * interval '1 day','ITEM_REVISION','PERSONAL'
            FROM generate_series(1,2000) n
            """, ws, scenario.item().getId(), scenario.item().getId(), ws);
        owner.execute("ANALYZE review");

        var read = reads.measure(() -> attempts.withoutChecks(ws, reader, since));

        assertThat(read.value()).isEmpty();
        assertThat(plans.indexScans(read.sql())).anySatisfy(scan -> {
            assertThat(scan.index()).isEqualTo("idx_review_profile_attempt");
            assertThat(scan.condition()).contains("workspace_id", "ordered_at >");
        });
    }

    @Test
    void shouldReadTheDevelopersCheckHistoryOnceForTheOverview() {
        seed(2 * works.size());
        var context = WorkspaceContext.fromWorkspace(scenario.workspace(), Set.of(), null);
        var measured = reads.measure(() -> overview.getOverview(context));

        assertThat(measured.value().latestReview()).isNotNull();
        // The page, its changes and both standing snapshots filter one history; the newest check is its own read.
        // The history is the one check read bounded by the look-back; the first-opportunity read spans all checks.
        assertThat(measured.sql())
                .filteredOn(sql -> sql.contains(" FROM review_check r ") && sql.contains("r.recorded_at>=?"))
                .hasSize(1);
    }

    /** Each read's statements, after checking that the read saw the seeded work. */
    private Map<String, Long> costs() {
        var context = WorkspaceContext.fromWorkspace(scenario.workspace(), Set.of(), null);
        Map<String, Long> costs = new LinkedHashMap<>();
        costs.put(
                "overview",
                cost(
                        () -> overview.getOverview(context),
                        read -> assertThat(read.latestReview()).isNotNull()));
        costs.put(
                "standings",
                cost(
                        () -> standings.getStandings(scenario.workspace().getId()),
                        read -> assertThat(read)
                                .singleElement()
                                .satisfies(standing -> assertThat(
                                                standing.toWorkOn().size()
                                                        + standing.strengths().size())
                                        .isPositive())));
        costs.put(
                "group standings",
                cost(
                        () -> groupStandings.getGroupStandings(
                                scenario.workspace().getId()),
                        read -> assertThat(read)
                                .singleElement()
                                .satisfies(group -> assertThat(group.standing())
                                        .isNotIn(PracticeStanding.NOT_OBSERVED, PracticeStanding.NO_OPPORTUNITY))));
        costs.put(
                "reviews",
                cost(
                        () -> reviewList.list(
                                context,
                                new OwnReviewFilter(null, null, null, null, null, false),
                                PageRequest.of(0, 10)),
                        read -> assertThat(read.getContent()).isNotEmpty()));
        costs.put(
                "checks",
                cost(
                        () -> checkList.listOwnChecks(
                                scenario.workspace().getId(),
                                new CheckFeedQuery(null, null, null, null, null, null, false, CheckSort.NEWEST),
                                PageRequest.of(0, 10)),
                        read -> assertThat(read.getContent()).isNotEmpty()));
        return costs;
    }

    /** How many times each standing read asks the mirror for the current revision of a piece of work. */
    private Map<String, Long> workReads() {
        var context = WorkspaceContext.fromWorkspace(scenario.workspace(), Set.of(), null);
        Map<String, Runnable> reads = new LinkedHashMap<>();
        reads.put("overview", () -> overview.getOverview(context));
        reads.put("standings", () -> standings.getStandings(scenario.workspace().getId()));
        reads.put(
                "group standings",
                () -> groupStandings.getGroupStandings(scenario.workspace().getId()));
        reads.put(
                "reviews",
                () -> reviewList.list(
                        context, new OwnReviewFilter(null, null, null, null, null, false), PageRequest.of(0, 5)));
        Map<String, Long> counts = new LinkedHashMap<>();
        reads.forEach((name, read) -> {
            clearInvocations(revisions);
            read.run();
            counts.put(name, revisionReads());
        });
        return counts;
    }

    private long revisionReads() {
        return mockingDetails(revisions).getInvocations().stream()
                .filter(invocation -> invocation.getMethod().getName().equals("compareRevision"))
                .count();
    }

    private <T> long cost(Supplier<T> read, Consumer<T> check) {
        var measured = reads.measure(read);
        check.accept(measured.value());
        return measured.cost().statements();
    }

    /**
     * {@code count} more checks, recorded a minute apart across the works with complete custody. Each replaces the
     * work's previous check, as a new review of the work does.
     */
    private void seed(int count) {
        var start = Instant.now().minus(1, ChronoUnit.HOURS);
        for (int index = 0; index < count; index++) {
            var at = start.plusSeconds(60L * seeded);
            var work = works.get(seeded % works.size());
            var check = data.check(work, seeded % 3 == 0 ? CheckOutcome.NOT_MET : CheckOutcome.MET, at);
            newestOnWork.put(work.item().getId(), check);
            seeded++;
            withCustody(check);
        }
    }

    private void withCustody(ReviewCheck check) {
        // Only capture writes custody receipts; the guard that refuses other writers stays on.
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            jdbc.execute("SET LOCAL session_replication_role=replica");
            jdbc.update(
                    "UPDATE review_item SET detail=coalesce(detail,'{}'::jsonb)||CAST(? AS jsonb) WHERE workspace_id=? AND (workspace_id,review_id,practice_id,item_id)=(SELECT workspace_id,review_id,practice_id,item_id FROM review_check WHERE id=?)",
                    completeCustody(),
                    check.getWorkspaceId(),
                    check.getId());
        });
    }

    /** A practice of the scenario's workspace that declares {@code kinds} as the sources its review reads. */
    private Practice practiceReading(String slug, List<String> kinds) {
        var original = DefinitionTestFixtures.definition();
        var definition = new PracticeDefinition(
                original.name(),
                original.reviewOn(),
                original.appliesWhen(),
                original.about(),
                new PracticeReads(kinds.stream()
                        .map(kind -> new PracticeReadSource(new SourceKind(kind), ReadNeed.REQUIRED))
                        .toList()),
                original.reviewedBy(),
                original.criteria(),
                original.script(),
                original.commentAtPlace(),
                original.guidance());
        return practiceVersions.create(new PracticeVersionService.NewPractice(
                scenario.workspace().getId(),
                slug,
                PracticeKind.of(scenario.item().getKind()),
                definition,
                null,
                1,
                scenario.account().getId()));
    }

    private void inShownGroup() {
        var group = jdbc.queryForObject(
                "INSERT INTO practice_group(workspace_id,slug,name) VALUES (?,'review-quality','Review quality') RETURNING id",
                Long.class,
                scenario.workspace().getId());
        jdbc.update(
                "UPDATE practice SET group_id=? WHERE id=?",
                group,
                scenario.practice().getId());
    }

    /** The Practice page shows feedback only to an account a provider identity signs in as. */
    private void signInIdentity() {
        var provider = providers
                .findByTypeAndServerUrl(IdentityProviderType.GITHUB, "https://github.com")
                .orElseGet(() -> providers.saveAndFlush(
                        new IdentityProvider(IdentityProviderType.GITHUB, "https://github.com")));
        var identity = new Identity();
        identity.setAccount(scenario.account());
        identity.setServerId(Objects.requireNonNull(provider.getId()));
        identity.setProviderUserKey("profile-read-cost-" + scenario.account().getId());
        identities.saveAndFlush(identity);
    }

    private Scenario onNewWork() {
        return data.onOtherWork(scenario);
    }

    private String completeCustody() {
        var detail = json.createObjectNode();
        detail.set("custody", json.valueToTree(new HistoryCustody(true, false, List.of(), List.of(), List.of())));
        return detail.toString();
    }
}
