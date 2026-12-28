package de.tum.cit.aet.hephaestus.reviews.profile;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.agentruns.spi.HistoryCustody;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackRepository;
import de.tum.cit.aet.hephaestus.mentor.feedback.page.PracticePageFeedbackBasis;
import de.tum.cit.aet.hephaestus.mentor.feedback.page.PracticePageFeedbackService;
import de.tum.cit.aet.hephaestus.mentor.feedback.page.dto.PracticePageCleanWorkDTO;
import de.tum.cit.aet.hephaestus.mentor.feedback.page.dto.PracticePageFeedbackDTO;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackIds;
import de.tum.cit.aet.hephaestus.practices.contract.ReadNeed;
import de.tum.cit.aet.hephaestus.practices.practice.Practice;
import de.tum.cit.aet.hephaestus.practices.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.practices.version.PracticeDefinition;
import de.tum.cit.aet.hephaestus.practices.version.PracticeGuidance;
import de.tum.cit.aet.hephaestus.practices.version.PracticeReadSource;
import de.tum.cit.aet.hephaestus.practices.version.PracticeReads;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersion;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.reviews.job.RuntimeJobTestData;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.model.ResultFacts;
import de.tum.cit.aet.hephaestus.reviews.result.PracticeGroupStandingService;
import de.tum.cit.aet.hephaestus.reviews.result.PracticeStandingService;
import de.tum.cit.aet.hephaestus.reviews.result.ResultFeedQuery;
import de.tum.cit.aet.hephaestus.reviews.result.ResultQueryService;
import de.tum.cit.aet.hephaestus.reviews.result.dto.PracticeStandingResultDTO;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewAdmissionData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.reviews.spi.Currentness;
import de.tum.cit.aet.hephaestus.reviews.spi.PracticeStanding;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultSort;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.QueryPlans;
import de.tum.cit.aet.hephaestus.testconfig.SqlReadMeasurement;
import de.tum.cit.aet.hephaestus.testconfig.SqlStatementCounter;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.item.Item;
import de.tum.cit.aet.hephaestus.work.item.ItemRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemSourceAccess;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmSourceFingerprints;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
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
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * The reads behind the Practice profile page cost a fixed number of statements, however many results and how
 * much Practice page feedback the developer's work has. Every row passes custody and source checks, so the whole
 * authorization path runs with explicit provider fingerprints for the synthetic work.
 */
class PracticeProfileReadCostIntegrationTest extends BaseIntegrationTest {
    @Autowired
    ReviewIntegrationData data;

    @Autowired
    SqlReadMeasurement reads;

    @Autowired
    WebTestClient http;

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
    PracticePageFeedbackService practicePageFeedback;

    @Autowired
    SqlStatementCounter statements;

    @Autowired
    PracticeProfileReviewService reviewList;

    @Autowired
    ResultQueryService resultList;

    @Autowired
    FeedbackRepository feedback;

    @Autowired
    IdentityProviderRepository providers;

    @Autowired
    IdentityRepository identities;

    @Autowired
    ItemRepository items;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    PlatformTransactionManager transactions;

    @Autowired
    JsonMapper json;

    @Autowired
    PracticeVersionService practiceVersions;

    @Autowired
    PracticePageFeedbackBasis pageBasis;

    @MockitoBean
    ScmItemSourceAccess source;

    Scenario scenario;

    List<Scenario> works;

    Map<Long, Result> newestOnWork = new HashMap<>();

    @Nullable
    Result newestProblem;

    int seeded;

    /** Whether seeded results keep no custody of their own and the receipt of their producing job vouches for them. */
    boolean vouchedByJob;

    @MockitoBean
    ScmSourceFingerprints sourceFingerprints;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        when(sourceFingerprints.supports(any())).thenReturn(true);
        when(sourceFingerprints.fingerprints(any(), any(), any(), any()))
                .thenReturn(Map.of(new SourceKind("scm.pull-request.diff"), "a".repeat(64)));
        scenario = data.scenario();
        works = List.of(scenario, onNewWork(), onNewWork());
        signInIdentity();
        inShownGroup();
        when(source.kinds()).thenReturn(Set.of(new ItemKind("scm.pull_request")));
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
                    stop_reason=CASE WHEN ?='PARTIAL' THEN 'RESULT_WITHHELD' END
                WHERE workspace_id=? AND id=?
                """, state, state, state, workspace, trial.review().getId());
        }

        assertThat(standings.getStandings(workspace)).isEqualTo(before);
        var after = overview.getOverview(context);
        assertThat(after.latestReview()).isEqualTo(page.latestReview());
        assertThat(after.changes()).isEqualTo(page.changes());
        assertThat(after.reviewedItems()).isEqualTo(page.reviewedItems());
        assertThat(after.activeReview()).isEqualTo(page.activeReview());
        assertThat(after.finishedWithoutObservations()).isEqualTo(page.finishedWithoutObservations());
    }

    @Test
    void shouldKeepEachProfileReadAtAFixedStatementCountWhenMoreResultsArriveOnTheSameWork() {
        seed(2 * works.size());
        var few = costs(1);
        seed(4 * works.size());
        var many = costs(3);

        // The practice page records the egress check of every unread piece it reads, one statement each. What the
        // pieces share (here one practice, work item and recipient) is read once for all of them.
        long fewPage = Objects.requireNonNull(few.remove("practice page feedback"));
        assertThat(many.remove("practice page feedback")).isEqualTo(fewPage + 2);
        assertThat(many).isEqualTo(few);
    }

    /**
     * Reading whether a result's sources are current reads the work behind it from the mirror. A standing quotes at
     * most five problems and three strengths of a practice, so it reads the work behind those, not behind every result
     * of its look-back. Each piece of work here holds one result, so a read of every result would ask about all 24.
     */
    @Test
    void shouldReadTheWorkBehindOnlyTheResultsAStandingCouldQuote() {
        works = IntStream.range(0, 24).mapToObj(index -> onNewWork()).toList();
        seed(works.size());

        var asked = workReads();
        // A standing quotes at most eight results of the one practice.
        assertThat(asked.get("standings")).isPositive().isLessThanOrEqualTo(8);
        assertThat(asked.get("group standings")).isPositive().isLessThanOrEqualTo(8);
        // The overview reads two such snapshots. It also asks whether later work resolved each piece of feedback,
        // which needs current proof of every later result of its practice, once for each edge of the window.
        assertThat(asked.get("overview")).isPositive().isLessThanOrEqualTo(2L * works.size() + 2 * 8);
    }

    /**
     * The review list narrows and pages the developer's whole history, but shows whether a result's sources are current
     * only for the reviews on the page. Each piece of work here holds one result of its own review, so a read of every
     * result would ask about all 24.
     */
    @Test
    void shouldReadTheWorkBehindOnlyTheReviewsOnTheListPage() {
        works = IntStream.range(0, 24).mapToObj(index -> onNewWork()).toList();
        seed(works.size());

        assertThat(workReads().get("reviews")).isPositive().isLessThanOrEqualTo(5);
    }

    /**
     * Practices declare different sources, and a reader answers each source on its own. A standing that quotes the
     * results of three practices on each piece of work therefore reads each piece once, for all their sources, rather
     * than once for each practice's set of them.
     */
    @Test
    void shouldReadEachPieceOfWorkOnceWhenThePracticesQuotedOnItReadDifferentSources() {
        when(sourceFingerprints.fingerprints(any(), any(), any(), any())).thenAnswer(call -> {
            Set<SourceKind> kinds = call.getArgument(1);
            return kinds.stream().collect(Collectors.toMap(Function.identity(), kind -> "a".repeat(64)));
        });
        var at = Instant.now().minus(1, ChronoUnit.HOURS);
        var diff = "scm.pull-request.diff";
        var core = "scm.pull-request.core";
        var sources = List.of(List.of(diff), List.of(diff, core), List.of(diff, core, "scm.pull-request.checks"));
        for (int index = 0; index < sources.size(); index++) {
            var practice = practiceReading("reads-sources-" + index, sources.get(index));
            for (var work : works)
                withCustody(data.resultWithDeclaredSources(
                        new Scenario(scenario.workspace(), scenario.account(), practice, work.item()),
                        ResultOutcome.MET,
                        at.plusSeconds(index)));
        }

        clearInvocations(sourceFingerprints);
        long started = System.nanoTime();
        var read = standings.getStandings(scenario.workspace().getId());
        var elapsed = Duration.ofNanos(System.nanoTime() - started);

        assertThat(read)
                .filteredOn(standing -> standing.slug().startsWith("reads-sources-"))
                .hasSize(sources.size())
                .allSatisfy(standing -> assertThat(standing.strengths()).hasSize(works.size()));
        assertThat(fingerprintReads()).isEqualTo(works.size());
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

        clearInvocations(sourceFingerprints);
        long started = System.nanoTime();
        var read = overview.getOverview(context);
        var elapsed = Duration.ofNanos(System.nanoTime() - started);

        assertThat(read.latestReview()).isNotNull();
        assertThat(fingerprintReads()).isPositive().isLessThanOrEqualTo(works.size());
        assertThat(elapsed).isLessThan(Duration.ofSeconds(5));
    }

    /**
     * An ended result's sources are stale whatever its work holds now, so reading whether they are current reads no
     * work for it. Oldest first, the list's page holds only results that a later review of their work replaced.
     */
    @Test
    void shouldReadNoWorkForTheEndedResultsOnTheReviewListPage() {
        works = IntStream.range(0, 12).mapToObj(index -> onNewWork()).toList();
        seed(2 * works.size());
        var context = WorkspaceContext.fromWorkspace(scenario.workspace(), Set.of(), null);

        clearInvocations(sourceFingerprints);
        long started = System.nanoTime();
        var page =
                reviewList.list(context, new OwnReviewFilter(null, null, null, null, null, true), PageRequest.of(0, 5));
        var elapsed = Duration.ofNanos(System.nanoTime() - started);

        assertThat(page.getContent())
                .hasSize(5)
                .allSatisfy(review -> assertThat(review.results())
                        .allSatisfy(result -> assertThat(result.currentness()).isEqualTo(Currentness.STALE)));
        assertThat(fingerprintReads()).isZero();
        assertThat(elapsed).isLessThan(Duration.ofSeconds(5));
    }

    /**
     * A result usually keeps no custody of its own: the receipt of the job that produced it vouches for it, and every
     * review has its own job. Standings and the overview check the receipt of every producing job in their look-back,
     * in a fixed number of statements however many jobs that is.
     */
    @Test
    void shouldCheckEveryProducingJobsReceiptAtAFixedStatementCount() {
        vouchedByJob = true;
        seed(2 * works.size());
        var few = receiptCosts();
        seed(4 * works.size());
        var many = receiptCosts();

        assertThat(many).isEqualTo(few);
    }

    /**
     * The batch answers each producing job on its own. A job whose receipt refuses custody keeps its result out of the
     * standings and the overview's history, while the other job of the same read still vouches for its own.
     */
    @Test
    void shouldLeaveOutTheResultOfAJobWhoseReceiptRefusesCustody() {
        vouchedByJob = true;
        works = List.of(onNewWork(), onNewWork());
        seed(2);
        var vouched =
                Objects.requireNonNull(newestOnWork.get(works.get(0).item().getId()));
        var refused =
                Objects.requireNonNull(newestOnWork.get(works.get(1).item().getId()));
        // A receipt still capturing refuses custody, as an interrupted capture leaves it.
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            jdbc.execute("SET LOCAL session_replication_role=replica");
            jdbc.update(
                    "UPDATE person_evidence_copy SET state='CAPTURING' WHERE workspace_id=? AND job_id="
                            + "(SELECT job_id FROM review_item WHERE workspace_id=? AND result_id=?)",
                    refused.getWorkspaceId(),
                    refused.getWorkspaceId(),
                    refused.getId());
        });

        var history = standings.history(
                scenario.workspace().getId(),
                Objects.requireNonNull(scenario.account().getId()),
                Instant.now().minus(1, ChronoUnit.DAYS));
        assertThat(history.permittedViews())
                .extracting(view -> view.result().id())
                .contains(vouched.getId())
                .doesNotContain(refused.getId());
        assertThat(standings.getStandings(scenario.workspace().getId()).stream()
                        .flatMap(standing -> Stream.concat(standing.toWorkOn().stream(), standing.strengths().stream()))
                        .map(PracticeStandingResultDTO::resultId))
                .doesNotContain(refused.getId());
    }

    /**
     * The Practice page asks whether later work closed each card. Only work that the change itself occasioned can
     * close one, never a review the developer asked for, so the page reads the work behind none of those. Every result
     * here comes from a requested review on its own piece of work, so a read of each later result would ask about
     * nearly all 24.
     */
    @Test
    void shouldReadTheWorkBehindNoRequestedReviewWhenThePracticePageLooksForWorkThatClosesACard() {
        works = IntStream.range(0, 24).mapToObj(index -> onNewWork()).toList();
        seed(works.size());

        clearInvocations(sourceFingerprints);
        var cards = practicePageFeedback.getOwnPracticePageFeedback(
                scenario.workspace().getId());

        assertThat(cards).isNotEmpty();
        assertThat(fingerprintReads()).isLessThanOrEqualTo(cards.size());
    }

    /** The page reads the practices of its cards at once, so 50 results cost it no more statements than one. */
    @Test
    void shouldReadFiftyPracticePageCardsAtTheStatementCountOfOne() {
        problemOnNewWork();
        long one = practicePageCost(1);
        for (int card = 1; card < 50; card++) problemOnNewWork();

        assertThat(practicePageCost(50)).isEqualTo(one);
    }

    @Test
    void shouldShowOnlyTheReadersFeedbackForTheRequestedWork() {
        var asked = problemOnNewWork();
        var unrelated = problemOnNewWork();
        var workspaceId = scenario.workspace().getId();

        assertThat(practicePageFeedback.getOwnWorkFeedback(workspaceId, asked.getItemId()))
                .singleElement()
                .isInstanceOfSatisfying(
                        PracticePageFeedbackDTO.class,
                        card -> assertThat(card.evidence())
                                .singleElement()
                                .satisfies(evidence ->
                                        assertThat(evidence.resultId()).isEqualTo(asked.getId())));
        assertThat(practicePageFeedback.getOwnWorkFeedback(workspaceId, unrelated.getItemId()))
                .hasSize(1);

        var other = data.scenario();
        assertThat(practicePageFeedback.getOwnWorkFeedback(other.workspace().getId(), asked.getItemId()))
                .isEmpty();
        var colleague = Jwt.withTokenValue("work-feedback-colleague")
                .header("alg", "none")
                .subject(String.valueOf(other.account().getId()))
                .build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(colleague));
        assertThat(practicePageFeedback.getOwnWorkFeedback(workspaceId, asked.getItemId()))
                .isEmpty();
    }

    @Test
    void shouldGiveTheWorkFeedbackOnlyToItsReaderEvenIfAnotherReaderIsAnAdmin() {
        var result = problemOnNewWork();
        var workspaceId = scenario.workspace().getId();
        assertThat(practicePageFeedback.getOwnWorkFeedback(workspaceId, result.getItemId()))
                .singleElement()
                .isInstanceOf(PracticePageFeedbackDTO.class);

        var admin = data.member(workspaceId);
        jdbc.update(
                "UPDATE membership SET role='ADMIN' WHERE workspace_id=? AND account_id=?", workspaceId, admin.getId());
        var token = Jwt.withTokenValue("other-workspace-admin")
                .header("alg", "none")
                .subject(String.valueOf(admin.getId()))
                .build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(token));

        assertThat(practicePageFeedback.getOwnWorkFeedback(workspaceId, result.getItemId()))
                .isEmpty();
    }

    @Test
    void shouldGiveTheWorkHistoryToThePersonAndExcludeItFromAnAdminsRead() {
        var result = problemOnNewWork();
        var workspaceId = scenario.workspace().getId();
        var path = "/workspaces/" + scenario.workspace().getWorkspaceSlug() + "/practices/items/" + result.getItemId();
        http.get()
                .uri(path)
                .headers(headers -> headers.setBearerAuth(ReviewIntegrationData.memberToken(scenario)))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.reviews.content[0].review.id")
                .isEqualTo(result.getReviewId().toString())
                .jsonPath("$.reviews.content[0].results[0].id")
                .isEqualTo(result.getId().toString());

        var admin = data.member(workspaceId);
        jdbc.update(
                "UPDATE membership SET role='ADMIN' WHERE workspace_id=? AND account_id=?", workspaceId, admin.getId());
        http.get()
                .uri(path)
                .headers(headers -> headers.setBearerAuth("mock-jwt-member-" + admin.getId()))
                .exchange()
                .expectStatus()
                .isNotFound();
    }

    /** The time closes a card on the page and in the profile's changes. */
    @Test
    void shouldCloseACardWhenItsPracticeFirstAskedSomethingElse() {
        var practice = scenario.practice();
        var asked = practice.getCurrentVersion();
        var definition = practiceVersions.definitionOf(asked);
        practiceVersions.append(practice, definition, null);
        var proposed = practiceVersions.propose(
                practice, DefinitionTestFixtures.withCriteria(definition, "A proposed criterion."), null);
        var card = UUID.randomUUID();
        assertThat(pageBasis.practiceChangedAt(Map.of(card, List.of(checkedWith(asked)))))
                .as("neither the same question nor a proposed version is a change")
                .isEmpty();

        var first = practiceVersions.append(
                practice, DefinitionTestFixtures.withCriteria(definition, "A first other criterion."), null);
        var second = practiceVersions.append(
                practice, DefinitionTestFixtures.withCriteria(definition, "A second other criterion."), null);
        var twoResults = UUID.randomUUID();
        var onTheProposed = UUID.randomUUID();
        var onTheFirst = UUID.randomUUID();
        var onTheSecond = UUID.randomUUID();
        var withoutVersion = UUID.randomUUID();
        var partlyWithoutVersion = UUID.randomUUID();

        assertThat(pageBasis.practiceChangedAt(Map.of(
                        card, List.of(checkedWith(asked)),
                        twoResults, List.of(checkedWith(first), checkedWith(asked)),
                        onTheProposed, List.of(checkedWith(proposed)),
                        onTheFirst, List.of(checkedWith(first)),
                        onTheSecond, List.of(checkedWith(second)),
                        withoutVersion, List.of(checkedWith(null)),
                        partlyWithoutVersion, List.of(checkedWith(null), checkedWith(asked)))))
                .containsOnly(
                        Map.entry(card, usedAt(first)),
                        Map.entry(twoResults, usedAt(first)),
                        Map.entry(onTheProposed, usedAt(first)),
                        Map.entry(onTheFirst, usedAt(second)),
                        Map.entry(partlyWithoutVersion, usedAt(first)));
    }

    @Test
    void shouldShowThePresentTitleAndGuidanceOfAPracticeThatChangedAfterTheResult() {
        problemOnNewWork();
        var original = DefinitionTestFixtures.definition();
        practiceVersions.append(
                scenario.practice(),
                new PracticeDefinition(
                        "Present title",
                        original.reviewOn(),
                        original.appliesWhen(),
                        original.about(),
                        original.reads(),
                        original.reviewedBy(),
                        original.criteria(),
                        original.script(),
                        original.scan(),
                        original.lineNotes(),
                        new PracticeGuidance("Present reason.", "Present example.", null, null, null),
                        null),
                null);

        assertThat(practicePageFeedback.getOwnPracticePageFeedback(
                        scenario.workspace().getId()))
                .singleElement()
                .isInstanceOfSatisfying(PracticePageFeedbackDTO.class, card -> {
                    assertThat(card.practiceName()).isEqualTo("Present title");
                    assertThat(card.whyItMatters()).isEqualTo("Present reason.");
                    assertThat(card.whatGoodLooksLike()).isEqualTo("Present example.");
                    assertThat(card.groupSlug()).isEqualTo("review-quality");
                });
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

        var read = reads.measure(() -> attempts.withoutObservations(ws, reader, since));

        assertThat(read.value()).isEmpty();
        assertThat(plans.indexScans(read.sql())).anySatisfy(scan -> {
            assertThat(scan.index()).isEqualTo("idx_review_profile_attempt");
            assertThat(scan.condition()).contains("workspace_id", "ordered_at >");
        });
    }

    @Test
    void shouldReadTheDevelopersResultHistoryOnceForTheOverview() {
        seed(2 * works.size());
        var context = WorkspaceContext.fromWorkspace(scenario.workspace(), Set.of(), null);
        var measured = reads.measure(() -> overview.getOverview(context));

        assertThat(measured.value().latestReview()).isNotNull();
        // The page, its changes and both standing snapshots filter one history; the newest result is its own read.
        // The history is the one result read bounded by the look-back; the first-opportunity read spans all results.
        assertThat(measured.sql())
                .filteredOn(sql -> sql.contains(" FROM result r ") && sql.contains("r.recorded_at>=?"))
                .hasSize(1);
    }

    @Test
    void shouldShowPracticePageFeedbackAsItStandsWhenTheReadingTransactionLoadedItBefore() {
        seed(works.size());
        var piece = practicePageFeedback(Objects.requireNonNull(newestProblem), true);
        var cards = new TransactionTemplate(transactions).execute(status -> {
            assertThat(feedback.findById(piece)).isPresent();
            jdbc.update("UPDATE feedback SET body='Name each change after its intent.' WHERE id=?", piece);
            return practicePageFeedback.getOwnPracticePageFeedback(
                    scenario.workspace().getId());
        });
        assertThat(cards)
                .filteredOn(card -> card.id().equals(piece))
                .singleElement()
                .isInstanceOfSatisfying(
                        PracticePageFeedbackDTO.class,
                        card -> assertThat(card.body()).isEqualTo("Name each change after its intent."));
    }

    /**
     * A card's clean work names the observations that the resolution selected, so the page reads no row per piece
     * of clean work: one piece and three cost the same.
     */
    @Test
    void shouldReadACardsCleanWorkAtAFixedStatementCount() {
        var start = Instant.now().minus(1, ChronoUnit.HOURS);
        var card = cardAbout(start);
        List<Result> clean = new ArrayList<>(List.of(cleanWork(start.plusSeconds(60))));
        long one = cleanWorkCost(card, clean);
        clean.add(cleanWork(start.plusSeconds(120)));
        clean.add(cleanWork(start.plusSeconds(180)));

        assertThat(cleanWorkCost(card, clean)).isEqualTo(one);
    }

    /**
     * Each piece of clean work names the developer's own row that counted it, not the newest row of its review on the
     * same practice and work: a row with no person, recorded later in the same review, is never named.
     */
    @Test
    void shouldNameTheRowThatCountedEachPieceOfCleanWork() {
        var start = Instant.now().minus(1, ChronoUnit.HOURS);
        var card = cardAbout(start);
        var counted = cleanWork(start.plusSeconds(60));
        var later = UUID.randomUUID();
        // A second row of the same review, practice and work, with no person and a later time.
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            jdbc.execute("SET LOCAL session_replication_role=replica");
            jdbc.update(
                    "INSERT INTO result SELECT (jsonb_populate_record(NULL::result, to_jsonb(r) || jsonb_build_object("
                            + "'id',CAST(? AS text),'person_account_id',NULL,'recorded_at',r.recorded_at+interval '1"
                            + " minute'))).* FROM result r WHERE r.id=?",
                    later.toString(),
                    counted.getId());
        });

        assertThat(cleanWorkOf(card)).singleElement().satisfies(work -> {
            assertThat(work.resultId()).isEqualTo(counted.getId());
            assertThat(work.reviewId()).isEqualTo(counted.getReviewId());
        });
    }

    /** A delivered card about a problem recorded at {@code at}, whose later work can close it. */
    private UUID cardAbout(Instant at) {
        var problem = data.result(scenario, ResultOutcome.NOT_MET, at);
        withCustody(problem);
        return practicePageFeedback(problem, true);
    }

    /** A clean review of new work at {@code at}, occasioned by the work itself, as only such a review closes a card. */
    private Result cleanWork(Instant at) {
        var result = data.result(onNewWork(), ResultOutcome.MET, at);
        jdbc.update(
                "UPDATE review SET origin='EVENT',requested_by_id=NULL WHERE workspace_id=? AND id=?",
                result.getWorkspaceId(),
                result.getReviewId());
        withCustody(result);
        return result;
    }

    private long cleanWorkCost(UUID card, List<Result> clean) {
        return writingCost(
                () -> practicePageFeedback.getOwnPracticePageFeedback(
                        scenario.workspace().getId()),
                read -> assertThat(read)
                        .filteredOn(each -> each.id().equals(card))
                        .singleElement()
                        .isInstanceOfSatisfying(
                                PracticePageFeedbackDTO.class,
                                each -> assertThat(each.cleanWork())
                                        .extracting(PracticePageCleanWorkDTO::resultId)
                                        .containsExactlyElementsOf(clean.stream()
                                                .map(Result::getId)
                                                .toList())));
    }

    private List<PracticePageCleanWorkDTO> cleanWorkOf(UUID card) {
        var cards = new TransactionTemplate(transactions)
                .execute(status -> practicePageFeedback.getOwnPracticePageFeedback(
                        scenario.workspace().getId()));
        return Objects.requireNonNull(cards).stream()
                .filter(each -> each.id().equals(card))
                .map(PracticePageFeedbackDTO.class::cast)
                .findFirst()
                .orElseThrow()
                .cleanWork();
    }

    /** An older card must not fall off the page because a developer has many others. */
    @Test
    void shouldListEveryPracticePageCardOfADeveloperWithManyOfThem() {
        seed(works.size());
        var problem = Objects.requireNonNull(newestProblem);
        var pieces = IntStream.range(0, 25)
                .mapToObj(index -> practicePageFeedback(problem, true))
                .toList();

        var cards = new TransactionTemplate(transactions)
                .execute(status -> practicePageFeedback.getOwnPracticePageFeedback(
                        scenario.workspace().getId()));

        assertThat(cards).extracting(card -> card.id()).containsAll(pieces);
    }

    /** Each read's statements, after checking that the read saw the seeded work. */
    private Map<String, Long> costs(int unreadPieces) {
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
                "results",
                cost(
                        () -> resultList.listOwnResults(
                                scenario.workspace().getId(),
                                new ResultFeedQuery(null, null, null, null, null, null, false, ResultSort.NEWEST),
                                PageRequest.of(0, 10)),
                        read -> assertThat(read.getContent()).isNotEmpty()));
        // Pieces no one has read yet go through the egress gate on every read.
        List<UUID> unread = new ArrayList<>();
        for (int piece = 0; piece < unreadPieces; piece++)
            unread.add(practicePageFeedback(Objects.requireNonNull(newestProblem), false));
        costs.put(
                "practice page feedback",
                writingCost(
                        () -> practicePageFeedback.getOwnPracticePageFeedback(
                                scenario.workspace().getId()),
                        read -> assertThat(read).isNotEmpty()));
        for (var piece : unread) {
            assertThat(jdbc.queryForObject(
                            "SELECT checks->'EGRESS' IS NOT NULL FROM feedback WHERE id=?", Boolean.class, piece))
                    .isTrue();
            // Read now, it counts among the delivered history of the next measurement.
            jdbc.update("UPDATE feedback SET state='DELIVERED',delivered_at=created_at WHERE id=?", piece);
        }
        return costs;
    }

    /** How many times each standing read asks the mirror for the current fingerprints of a piece of work. */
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
            clearInvocations(sourceFingerprints);
            read.run();
            counts.put(name, fingerprintReads());
        });
        return counts;
    }

    /** The statements of each read that checks the custody of its whole look-back. */
    private Map<String, Long> receiptCosts() {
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
                        read -> assertThat(read).hasSize(1)));
        costs.put(
                "group standings",
                cost(
                        () -> groupStandings.getGroupStandings(
                                scenario.workspace().getId()),
                        read -> assertThat(read).hasSize(1)));
        return costs;
    }

    private long fingerprintReads() {
        return mockingDetails(sourceFingerprints).getInvocations().stream()
                .filter(invocation -> invocation.getMethod().getName().equals("fingerprints"))
                .count();
    }

    private <T> long cost(Supplier<T> read, Consumer<T> check) {
        var measured = reads.measure(read);
        check.accept(measured.value());
        return measured.cost().statements();
    }

    /** The Practice page read records first reads and locks the feedback it shows, so it runs in a writing transaction. */
    private <T> long writingCost(Supplier<T> read, Consumer<T> check) {
        var measured = statements.measure(() -> new TransactionTemplate(transactions).execute(status -> read.get()));
        var value = Objects.requireNonNull(measured.value());
        check.accept(value);
        return measured.statements();
    }

    /**
     * {@code count} more results, recorded a minute apart across the works with complete custody. Each replaces the
     * claim the work's previous result held, as a new review of the work does.
     */
    private void seed(int count) {
        var start = Instant.now().minus(1, ChronoUnit.HOURS);
        for (int index = 0; index < count; index++) {
            var at = start.plusSeconds(60L * seeded);
            var work = works.get(seeded % works.size());
            var previous = newestOnWork.get(work.item().getId());
            if (previous != null) data.end(previous, at);
            var result = data.result(work, seeded % 3 == 0 ? ResultOutcome.NOT_MET : ResultOutcome.MET, at);
            newestOnWork.put(work.item().getId(), result);
            if (result.getOutcome() == ResultOutcome.NOT_MET) {
                practicePageFeedback(result, true);
                newestProblem = result;
            }
            seeded++;
            withCustody(result);
        }
    }

    /** A result of the scenario's practice, checked with {@code version}; null as in history from before versions. */
    private ResultFacts checkedWith(@Nullable PracticeVersion version) {
        return Result.builder()
                .id(UUID.randomUUID())
                .workspaceId(scenario.workspace().getId())
                .reviewId(UUID.randomUUID())
                .practiceId(scenario.practice().getId())
                .practiceVersionId(version == null ? null : version.getId())
                .itemId(scenario.item().getId())
                .itemKind(scenario.item().getKind().value())
                .itemPath(scenario.item().getPath())
                .developerId(scenario.account().getId())
                .outcome(ResultOutcome.NOT_MET)
                .evidenceVersion((short) 1)
                .recordedAt(Instant.now())
                .build()
                .facts();
    }

    /** When the version came into use, which is later than its creation time. */
    private Instant usedAt(PracticeVersion version) {
        return Objects.requireNonNull(jdbc.queryForObject(
                        "SELECT used_at FROM practice_version_use WHERE practice_version_id = ?",
                        Timestamp.class,
                        version.getId()))
                .toInstant();
    }

    /** A problem on work of its own, with delivered Practice page feedback about it. */
    private Result problemOnNewWork() {
        var result =
                data.result(onNewWork(), ResultOutcome.NOT_MET, Instant.now().minus(1, ChronoUnit.HOURS));
        practicePageFeedback(result, true);
        withCustody(result);
        return result;
    }

    private long practicePageCost(int cards) {
        return writingCost(
                () -> practicePageFeedback.getOwnPracticePageFeedback(
                        scenario.workspace().getId()),
                read -> assertThat(read).hasSize(cards));
    }

    private void withCustody(Result result) {
        // Only capture writes custody receipts; the guard that refuses other writers stays on.
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            jdbc.execute("SET LOCAL session_replication_role=replica");
            if (vouchedByJob) producedByJob(result);
            else
                jdbc.update(
                        "UPDATE review_item SET detail=detail||CAST(? AS jsonb) WHERE workspace_id=? AND result_id=?",
                        completeCustody(),
                        result.getWorkspaceId(),
                        result.getId());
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
                new PracticeReads(
                        original.reads().contract(),
                        kinds.stream()
                                .map(kind -> new PracticeReadSource(new SourceKind(kind), ReadNeed.REQUIRED))
                                .toList()),
                original.reviewedBy(),
                original.criteria(),
                original.script(),
                original.scan(),
                original.lineNotes(),
                original.guidance(),
                null);
        return practiceVersions.create(new PracticeVersionService.NewPractice(
                scenario.workspace().getId(),
                slug,
                scenario.item().getKind(),
                definition,
                null,
                1,
                scenario.account().getId()));
    }

    private UUID practicePageFeedback(Result bound, boolean delivered) {
        var id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO feedback(id,workspace_id,review_id,item_id,item_kind,person_account_id,destination,state,body,created_at,"
                        + "delivered_at) VALUES(?,?,?,?,(SELECT kind FROM item WHERE id=? AND workspace_id=?),?,'PRACTICE_PAGE',?,'Keep each change focused.',?,?)",
                id,
                bound.getWorkspaceId(),
                bound.getReviewId(),
                bound.getItemId(),
                bound.getItemId(),
                bound.getWorkspaceId(),
                bound.getDeveloperId(),
                delivered ? "DELIVERED" : "READY",
                Timestamp.from(bound.getRecordedAt()),
                delivered ? Timestamp.from(bound.getRecordedAt()) : null);
        jdbc.update(
                "INSERT INTO text_source(id,workspace_id,feedback_id,result_id,person_account_id,ordinal)"
                        + " VALUES(?,?,?,?,?,0)",
                FeedbackIds.basis(id, bound.getId(), null),
                bound.getWorkspaceId(),
                id,
                bound.getId(),
                bound.getDeveloperId());
        return id;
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
        identity.setProviderId(Objects.requireNonNull(provider.getId()));
        identity.setProviderUserKey("profile-read-cost-" + scenario.account().getId());
        identities.saveAndFlush(identity);
    }

    private Scenario onNewWork() {
        var item = new Item();
        item.setWorkspaceId(scenario.workspace().getId());
        item.setKind(scenario.item().getKind());
        item.setSourceId(ThreadLocalRandom.current().nextLong(1000000000000L, Long.MAX_VALUE));
        item.setCreatedAt(Instant.now().minus(2, ChronoUnit.HOURS));
        return new Scenario(scenario.workspace(), scenario.account(), scenario.practice(), items.saveAndFlush(item));
    }

    /** Binds the result to a completed job whose READY receipt indexes every copy of the job's capture. */
    private void producedByJob(Result result) {
        var job = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO review_job(id,review_id,workspace_id,status,run_id,attempt,processing_status,trace_id,input,"
                        + "config_snapshot,submitted_at,completed_at)"
                        + " VALUES(?,?,?,'COMPLETED',?,1,'NONE',?,'{}'::jsonb,'{}'::jsonb,now(),now())",
                job,
                result.getReviewId(),
                result.getWorkspaceId(),
                RuntimeJobTestData.insertRun(jdbc, result.getWorkspaceId(), result.getReviewId(), "COMPLETED", 1),
                job.toString().replace("-", ""));
        jdbc.update(
                "UPDATE review_item SET job_id=? WHERE workspace_id=? AND result_id=?",
                job,
                result.getWorkspaceId(),
                result.getId());
        jdbc.update(
                "INSERT INTO person_evidence_copy(id,workspace_id,job_id,state,payload) VALUES(?,?,?,'READY',"
                        + "CAST(? AS jsonb))",
                UUID.randomUUID(),
                result.getWorkspaceId(),
                job,
                "{\"dependencies\":\"COMPLETE\",\"identities\":[],\"repositories\":[],\"copiedJobs\":[]}");
    }

    private String completeCustody() {
        var detail = json.createObjectNode();
        detail.set("custody", json.valueToTree(new HistoryCustody(true, false, List.of(), List.of(), List.of())));
        return detail.toString();
    }
}
