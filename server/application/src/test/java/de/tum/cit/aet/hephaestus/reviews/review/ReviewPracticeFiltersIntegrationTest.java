package de.tum.cit.aet.hephaestus.reviews.review;

import static de.tum.cit.aet.hephaestus.reviews.review.ReviewPracticeFilters.MAX_CANDIDATE_PINS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.practices.practice.PracticeGroup;
import de.tum.cit.aet.hephaestus.practices.practice.PracticeGroupRepository;
import de.tum.cit.aet.hephaestus.practices.practice.PracticeRepository;
import de.tum.cit.aet.hephaestus.practices.spi.PracticeKind;
import de.tum.cit.aet.hephaestus.practices.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.reviews.check.CheckQueryFilter;
import de.tum.cit.aet.hephaestus.reviews.check.CheckRepository;
import de.tum.cit.aet.hephaestus.reviews.check.ProblemQueryFilter;
import de.tum.cit.aet.hephaestus.reviews.model.CheckFacts;
import de.tum.cit.aet.hephaestus.reviews.model.ReviewCheck;
import de.tum.cit.aet.hephaestus.reviews.problem.FindingRepository;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.spi.CheckMarkKind;
import de.tum.cit.aet.hephaestus.reviews.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.CheckSort;
import de.tum.cit.aet.hephaestus.reviews.spi.Currentness;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewListSort;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.QueryPlans;
import de.tum.cit.aet.hephaestus.testconfig.SqlStatementCounter;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.item.ItemRepository;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.SqlParameterValue;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

class ReviewPracticeFiltersIntegrationTest extends BaseIntegrationTest {
    private static final String PINS = "SELECT DISTINCT r.practice_version_id";
    private static final ProblemQueryFilter OPEN =
            new ProblemQueryFilter(null, null, null, true, ReviewListSort.NEWEST);
    private static final PageRequest PAGE = PageRequest.ofSize(20);

    @Autowired
    PracticeVersionService versions;

    @Autowired
    ReviewIntegrationData reviews;

    @Autowired
    ReviewRepository reviewRows;

    @Autowired
    CheckRepository checks;

    @Autowired
    SqlStatementCounter statements;

    @Autowired
    FindingRepository findings;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate fixtureRows;

    @Autowired
    ReviewLookupData lookup;

    @Autowired
    ItemRepository items;

    QueryPlans plans;
    ReviewIntegrationData.Scenario scenario;
    ReviewCheck check;
    long ws;
    long account;
    String slug;

    @BeforeEach
    void seedReview(@Autowired Environment environment) {
        plans = new QueryPlans(environment);
        var seeded = reviews.scenario();
        // Only work that can be read again has a current check.
        var work = lookup.work(seeded.workspace(), IdentityProviderType.GITHUB, true);
        scenario = new ReviewIntegrationData.Scenario(
                seeded.workspace(),
                seeded.account(),
                seeded.practice(),
                items.findById(work.itemId()).orElseThrow());
        ws = scenario.workspace().getId();
        account = Objects.requireNonNull(scenario.account().getId());
        slug = scenario.practice().getSlug();
        check = capturedCheck(scenario, Instant.now().minusSeconds(60));
    }

    /** A check whose review captured the pull request as it is stored now. */
    private ReviewCheck capturedCheck(ReviewIntegrationData.Scenario target, Instant at) {
        var recorded = reviews.operationalCheck(target, CheckOutcome.NOT_MET, at);
        fixtureRows.update(
                "UPDATE review_practice SET capture_decision=?::jsonb WHERE workspace_id=? AND review_id=?",
                reviews.capturedSources(target, Set.of(new SourceKind("scm.pull-request.core")))
                        .toString(),
                ws,
                recorded.getReviewId());
        return recorded;
    }

    private void anotherCheck() {
        var practice = versions.create(new PracticeVersionService.NewPractice(
                ws,
                "other-" + UUID.randomUUID().toString().substring(0, 8),
                PracticeKind.of(scenario.item().getKind()),
                DefinitionTestFixtures.definition(),
                null,
                0,
                account));
        var target =
                new ReviewIntegrationData.Scenario(scenario.workspace(), reviews.member(ws), practice, scenario.item());
        capturedCheck(target, Instant.now());
    }

    /** The filter of the staff pages, which alone take a currentness filter. */
    private static CheckQueryFilter current(@Nullable String practice) {
        return currentForPerson(practice).forStaff();
    }

    private static CheckQueryFilter currentForPerson(@Nullable String practice) {
        return new CheckQueryFilter(
                null, null, null, practice, null, null, null, null, Currentness.CURRENT, null, null, null, null);
    }

    @Test
    void shouldKeepCountsAndProblemOrderWhenFilteringOnePractice() {
        ReviewIntegrationData.seeAnotherProblem(
                jdbc,
                check.getId(),
                findings.findSeen(ws, List.of(check.getId())).getFirst().requireProblemId());
        anotherCheck();
        var filter = new ReviewFilterParams(null, null, null, null, slug, null, null, null, null, null);
        assertThat(reviewRows.search(ws, filter, PAGE).getContent())
                .extracting(Review::getId)
                .containsExactly(check.getReviewId());
        assertThat(reviewRows.countMatching(ws, filter)).isOne();
        assertThat(checks.countMatching(ws, current("unknown"), false)).isZero();
        assertThat(checks.countProblems(ws, current(slug), OPEN)).isEqualTo(2);
        assertThat(checks.problems(ws, current(slug), OPEN, PageRequest.of(1, 1))
                        .getContent())
                .singleElement()
                .satisfies(problem -> assertThat(problem.getPosition()).isOne());
        reviews.mark(check, CheckMarkKind.INCORRECT, account);
        // The mark does not change which reviews a practice finds, as it would show staff a personal check's
        // mark.
        assertThat(reviewRows.countMatching(ws, filter)).isOne();
        assertThat(checks.countProblems(ws, current(slug), OPEN)).isZero();
    }

    @Test
    void shouldCountAndListOnlyResultsInTheSelectedGroup(
            @Autowired PracticeGroupRepository groups, @Autowired PracticeRepository practices) {
        anotherCheck();
        var group = new PracticeGroup();
        group.setWorkspaceId(scenario.workspace().getId());
        group.setSlug("change-checks");
        group.setName("Change checks");
        var practice = practices.findById(check.getPracticeId()).orElseThrow();
        practice.setGroup(groups.saveAndFlush(group));
        practices.saveAndFlush(practice);

        var filter = new CheckQueryFilter(
                null, null, null, null, group.getSlug(), null, null, null, null, null, null, null, null);
        assertThat(checks.countMatching(ws, CheckQueryFilter.ALL, false)).isEqualTo(2);
        assertThat(checks.countMatching(ws, filter, false)).isOne();
        assertThat(checks.list(ws, filter, CheckSort.NEWEST, false, PAGE).getContent())
                .extracting(ReviewCheck::getId)
                .containsExactly(check.getId());
    }

    @Test
    void shouldKeepPersonalFindingsOutOfTheStaffCandidates() {
        var other = versions.create(new PracticeVersionService.NewPractice(
                ws,
                "personal-only",
                PracticeKind.of(scenario.item().getKind()),
                DefinitionTestFixtures.definition(),
                null,
                0,
                scenario.account().getId()));
        var personal = reviews.check(
                new ReviewIntegrationData.Scenario(scenario.workspace(), scenario.account(), other, scenario.item()),
                CheckOutcome.NOT_MET,
                Instant.now().minusSeconds(30));
        long operationalPin = Objects.requireNonNull(check.getPracticeVersionId());
        long personalPin = Objects.requireNonNull(personal.getPracticeVersionId());

        var person = statements.measure(() -> checks.list(ws, currentForPerson(null), CheckSort.NEWEST, false, PAGE));
        var staff = statements.measure(() -> checks.list(ws, current(null), CheckSort.NEWEST, false, PAGE));

        assertThat(pins(person, List.of(ws))).containsExactlyInAnyOrder(operationalPin, personalPin);
        assertThat(pins(staff, List.of(ws))).containsExactly(operationalPin);
        assertThat(staff.value().getContent()).extracting(ReviewCheck::getId).containsExactly(check.getId());
        assertThat(checks.countMatching(ws, current(null), false)).isOne();
        assertThat(checks.countMatching(ws, current(other.getSlug()), false)).isZero();
    }

    @Test
    void shouldBoundCandidateSizesAndStatementCountsWhenMorePracticesMatch() {
        var one = cost(1);
        for (int i = 1; i < 12; i++) anotherCheck();
        assertThat(cost(12)).isEqualTo(one);
        var history = statements.measure(() -> checks.forDevelopersSince(ws, List.of(account), Instant.EPOCH, true));
        assertThat(history.value()).extracting(CheckFacts::id).containsExactly(check.getId());
        candidates(history, 1, List.of(ws, account, Timestamp.from(Instant.EPOCH)));
        var all = statements.measure(() -> checks.forDevelopersSince(ws, List.of(account), Instant.EPOCH, false));
        assertThat(all.value()).extracting(CheckFacts::id).containsExactly(check.getId());
        assertThat(all.sql()).noneMatch(sql -> sql.contains(PINS) || sql.contains("JOIN practice"));
    }

    private List<Long> cost(int count) {
        var rows = statements.measure(() -> checks.list(ws, current(null), CheckSort.NEWEST, false, PAGE));
        var problems = statements.measure(() -> checks.problems(ws, current(null), OPEN, PAGE));
        assertThat(rows.value().getContent())
                .hasSize(count)
                .extracting(ReviewCheck::getId)
                .contains(check.getId());
        assertThat(problems.value().getTotalElements()).isEqualTo(count);
        candidates(rows, count, List.of(ws));
        candidates(problems, count, List.of(ws));
        return List.of(rows.statements(), problems.statements());
    }

    @Test
    void shouldRejectAnExtraPinInsteadOfTruncatingTheSelection(
            @Autowired ReviewPracticeFilters filters, @Autowired TransactionTemplate transactions) {
        var params = new HashMap<String, Object>();
        params.put("size", MAX_CANDIDATE_PINS + 1);
        assertThatThrownBy(() -> transactions.executeWithoutResult(status -> filters.bindCurrentPins(
                        ws,
                        " FROM generate_series(1,:size) r(practice_version_id)",
                        new StringBuilder(" WHERE true"),
                        params)))
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        error -> assertThat(error.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT))
                .hasMessageContaining("Narrow the selection");
        assertThat(params).doesNotContainKey("currentPins");
    }

    /** Plans the SQL that went to JDBC, so a change to a query is checked too. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldReadCandidatesAndPagesThroughAnIndexWithAndWithoutAPracticeFilter(boolean filtered) {
        anotherCheck();
        var practice = filtered ? slug : null;
        int expected = filtered ? 1 : 2;
        String selected = "{" + check.getPracticeId() + "}";
        checkSlugPages(practice);
        var rows = statements.measure(() -> checks.list(ws, current(practice), CheckSort.NEWEST, false, PAGE));
        var problems = statements.measure(() -> checks.problems(ws, current(practice), OPEN, PAGE));
        var resultArgs = new ArrayList<Object>(List.of(ws));
        if (filtered) {
            resultArgs.add(selected);
        }
        assertIndexed(rows, expected, resultArgs, "SELECT r.* FROM review_check");
        assertIndexed(problems, expected, resultArgs, "SELECT child.*");
        if (!filtered) {
            var history =
                    statements.measure(() -> checks.forDevelopersSince(ws, List.of(account), Instant.EPOCH, true));
            assertIndexed(
                    history,
                    1,
                    List.of(ws, account, Timestamp.from(Instant.EPOCH)),
                    "SELECT r.id,r.workspace_id,r.review_id");
            var staff = CheckQueryFilter.ALL.forStaff();
            var all = statements.measure(() -> checks.list(ws, staff, CheckSort.NEWEST, false, PAGE));
            assertThat(all.sql()).noneMatch(sql -> sql.contains(PINS) || sql.contains("FROM practice "));
            assertIndexed(sql(all, "SELECT r.* FROM review_check"));
        }
    }

    private void checkSlugPages(@Nullable String practice) {
        var filter = new ReviewFilterParams(null, null, null, null, practice, null, null, null, null, null);
        var reviewsPage = statements.measure(() -> reviewRows.search(ws, filter, PAGE));
        String lookup = "SELECT p.id FROM practice p";
        if (practice != null) {
            var absent = new SqlParameterValue(Types.VARCHAR, null);
            var args = List.of(ws, practice, practice, absent, absent);
            String query = sql(reviewsPage, lookup);
            var matches = fixtureRows.queryForList(query, Long.class, args.toArray());
            assertThat(matches).containsExactly(check.getPracticeId());
            assertIndexed(query);
        } else {
            assertThat(reviewsPage.sql()).noneMatch(query -> query.contains(lookup));
        }
        assertIndexed(sql(reviewsPage, "SELECT q.* FROM review q"));
    }

    private void candidates(SqlStatementCounter.Measurement<?> read, int expected, List<?> args) {
        assertThat(sql(read, PINS)).contains("LIMIT " + (MAX_CANDIDATE_PINS + 1));
        assertThat(pins(read, args))
                .hasSize(expected)
                .hasSizeLessThanOrEqualTo(MAX_CANDIDATE_PINS)
                .doesNotHaveDuplicates()
                .contains(Objects.requireNonNull(check.getPracticeVersionId()));
    }

    private List<Long> pins(SqlStatementCounter.Measurement<?> read, List<?> args) {
        return fixtureRows.queryForList(sql(read, PINS), Long.class, args.toArray()).stream()
                .map(Objects::requireNonNull)
                .toList();
    }

    private void assertIndexed(SqlStatementCounter.Measurement<?> read, int expected, List<?> args, String page) {
        candidates(read, expected, args);
        assertIndexed(sql(read, PINS));
        assertIndexed(sql(read, page));
    }

    /** No table is read in full because no index serves its filter. */
    private void assertIndexed(String query) {
        assertThat(plans.fullScans(List.of(query))).isEmpty();
    }

    private static String sql(SqlStatementCounter.Measurement<?> read, String fragment) {
        var matches =
                read.sql().stream().filter(query -> query.contains(fragment)).toList();
        assertThat(matches).as(fragment).hasSize(1);
        return matches.getFirst();
    }
}
