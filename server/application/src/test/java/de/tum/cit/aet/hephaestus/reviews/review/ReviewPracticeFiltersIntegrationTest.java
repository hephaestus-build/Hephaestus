package de.tum.cit.aet.hephaestus.reviews.review;

import static de.tum.cit.aet.hephaestus.reviews.review.ReviewPracticeFilters.MAX_CANDIDATE_PINS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.practices.practice.PracticeGroup;
import de.tum.cit.aet.hephaestus.practices.practice.PracticeGroupRepository;
import de.tum.cit.aet.hephaestus.practices.practice.PracticeRepository;
import de.tum.cit.aet.hephaestus.practices.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.model.ResultFacts;
import de.tum.cit.aet.hephaestus.reviews.result.ProblemQueryFilter;
import de.tum.cit.aet.hephaestus.reviews.result.ResultQueryFilter;
import de.tum.cit.aet.hephaestus.reviews.result.ResultRepository;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.review.report.ScanMembershipQueries.ItemFilter;
import de.tum.cit.aet.hephaestus.reviews.review.report.ScanMembershipQueries.ProblemFilter;
import de.tum.cit.aet.hephaestus.reviews.scan.ScanReportTestData;
import de.tum.cit.aet.hephaestus.reviews.spi.Currentness;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultMarkKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultSort;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewListSort;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.QueryPlans;
import de.tum.cit.aet.hephaestus.testconfig.SqlStatementCounter;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Objects;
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
    ScanReportTestData data;

    @Autowired
    ReviewIntegrationData reviews;

    @Autowired
    ReviewRepository scans;

    @Autowired
    ResultRepository results;

    @Autowired
    SqlStatementCounter statements;

    @Autowired
    JdbcTemplate jdbc;

    QueryPlans plans;
    ScanReportTestData.Scenario scenario;
    Review scan;
    Result file;
    long ws;
    long account;
    String slug;

    @BeforeEach
    void seedScan(@Autowired Environment environment) {
        plans = new QueryPlans(environment);
        scenario = data.scenario();
        scan = data.scan(scenario, ReviewStatus.COMPLETE, Instant.now().minusSeconds(60));
        ws = scan.getWorkspaceId();
        account = Objects.requireNonNull(scenario.owner().account().getId());
        slug = scenario.owner().practice().getSlug();
        file = data.result(scenario, scan, account);
    }

    /** The filter of the staff pages, which alone take a currentness filter. */
    private static ResultQueryFilter current(@Nullable String practice) {
        return currentForPerson(practice).forStaff(TeamContent.NONE);
    }

    private static ResultQueryFilter currentForPerson(@Nullable String practice) {
        return new ResultQueryFilter(
                null, null, null, practice, null, null, null, null, Currentness.CURRENT, null, null, null, null);
    }

    private static ProblemFilter open(@Nullable String practice) {
        return new ProblemFilter(practice, null, null, null, true);
    }

    @Test
    void shouldKeepCountsAndCursorTiesWhenFilteringOnePractice() {
        data.repositoryPractice(scenario, scan, true);
        var filter = new ReviewFilterParams(null, null, null, null, slug, null, null, null, null, null, null);
        assertThat(scans.search(ws, filter, null, account, TeamContent.NONE, PAGE)
                        .getContent())
                .extracting(Review::getId)
                .containsExactly(scan.getId());
        assertThat(scans.countMatching(ws, filter, account, TeamContent.NONE)).isOne();
        assertThat(scans.items(scan, null, 1, new ItemFilter(slug, null, null, null, null)))
                .singleElement()
                .satisfies(item -> assertThat(item.resultId()).isEqualTo(file.getId()));
        var first = scans.problems(scan, null, 1, open(slug)).getFirst();
        var second = scans.problems(scan, first.cursor(), 1, open(slug)).getFirst();
        assertThat(first.resultId()).isEqualTo(file.getId());
        assertThat(second.resultId()).isEqualTo(file.getId());
        assertThat(second.cursor().position()).isGreaterThan(first.cursor().position());
        assertThat(scans.problems(scan, second.cursor(), 1, open(slug))).isEmpty();
        var ids = List.of(scan.getId());
        var proofs = scans.proofIds(ws, ids, null, 20, null, true);
        assertThat(proofs).hasSize(2).doesNotHaveDuplicates().contains(file.getId());
        assertThat(scans.proofIds(ws, ids, proofs.getFirst(), 1, null, true)).containsExactly(proofs.getLast());
        assertThat(results.countMatching(ws, current("unknown"), false)).isZero();
        assertThat(results.countProblems(ws, current(slug), OPEN)).isEqualTo(2);
        assertThat(results.problems(ws, current(slug), OPEN, PageRequest.of(1, 1))
                        .getContent())
                .singleElement()
                .satisfies(problem ->
                        assertThat(problem.getId()).isEqualTo(second.cursor().problemId()));
        reviews.mark(file, ResultMarkKind.INCORRECT, account);
        // The mark does not change which reviews a practice finds, as it would show staff a personal observation's
        // mark.
        assertThat(scans.countMatching(ws, filter, account, TeamContent.NONE)).isOne();
        assertThat(results.countProblems(ws, current(slug), OPEN)).isZero();
        assertThat(scans.problems(scan, null, 20, open(slug))).isEmpty();
        assertThat(scans.proofIds(ws, ids, null, 20, file.getPracticeId(), true))
                .isEmpty();
        assertThat(scans.proofIds(ws, ids, null, 20, file.getPracticeId(), false))
                .containsExactly(file.getId());
    }

    @Test
    void shouldCountAndListOnlyResultsInTheSelectedGroup(
            @Autowired PracticeGroupRepository groups, @Autowired PracticeRepository practices) {
        data.repositoryPractice(scenario, scan, true);
        var group = new PracticeGroup();
        group.setWorkspace(scenario.owner().workspace());
        group.setSlug("file-checks");
        group.setName("File checks");
        var practice = practices.findById(file.getPracticeId()).orElseThrow();
        practice.setGroup(groups.saveAndFlush(group));
        practices.saveAndFlush(practice);

        var filter = new ResultQueryFilter(
                null, null, null, null, group.getSlug(), null, null, null, null, null, null, null, null);
        assertThat(results.countMatching(ws, ResultQueryFilter.ALL, false)).isEqualTo(2);
        assertThat(results.countMatching(ws, filter, false)).isOne();
        assertThat(results.list(ws, filter, ResultSort.NEWEST, false, PAGE).getContent())
                .extracting(Result::getId)
                .containsExactly(file.getId());
    }

    @Test
    void shouldKeepPersonalFindingsOutOfTheStaffCandidates(@Autowired PracticeVersionService versions) {
        var owner = scenario.owner();
        var other = versions.create(new PracticeVersionService.NewPractice(
                ws,
                "personal-only",
                owner.item().getKind(),
                DefinitionTestFixtures.definition(),
                null,
                0,
                owner.account().getId()));
        var personal = reviews.result(
                new ReviewIntegrationData.Scenario(owner.workspace(), owner.account(), other, owner.item()),
                ResultOutcome.NOT_MET,
                Instant.now().minusSeconds(30));
        long filePin = Objects.requireNonNull(file.getPracticeVersionId());
        long personalPin = Objects.requireNonNull(personal.getPracticeVersionId());

        var person = statements.measure(() -> results.list(ws, currentForPerson(null), ResultSort.NEWEST, false, PAGE));
        var staff = statements.measure(() -> results.list(ws, current(null), ResultSort.NEWEST, false, PAGE));

        assertThat(pins(person, List.of(ws))).containsExactlyInAnyOrder(filePin, personalPin);
        assertThat(pins(staff, List.of(ws, "{}", "{}"))).containsExactly(filePin);
        assertThat(staff.value().getContent()).extracting(Result::getId).containsExactly(file.getId());
        assertThat(results.countMatching(ws, current(null), false)).isOne();
        assertThat(results.countMatching(ws, current(other.getSlug()), false)).isZero();
    }

    @Test
    void shouldBoundCandidateSizesAndStatementCountsWhenMorePracticesMatch() {
        var one = cost(1);
        for (int i = 1; i < 12; i++) data.repositoryPractice(scenario, scan, true);
        assertThat(cost(12)).isEqualTo(one);
        var history =
                statements.measure(() -> results.forDevelopersSince(ws, List.of(account), Instant.EPOCH, true, false));
        assertThat(history.value()).extracting(ResultFacts::id).containsExactly(file.getId());
        candidates(history, 1, List.of(ws, account, Timestamp.from(Instant.EPOCH)));
        var all =
                statements.measure(() -> results.forDevelopersSince(ws, List.of(account), Instant.EPOCH, false, false));
        assertThat(all.value()).extracting(ResultFacts::id).containsExactly(file.getId());
        assertThat(all.sql()).noneMatch(sql -> sql.contains(PINS) || sql.contains("JOIN practice"));
    }

    private List<Long> cost(int count) {
        var rows = statements.measure(() -> results.list(ws, current(null), ResultSort.NEWEST, false, PAGE));
        var problems = statements.measure(() -> results.problems(ws, current(null), OPEN, PAGE));
        var scanProblems = statements.measure(() -> scans.problems(scan, null, 20, open(null)));
        var proofs = statements.measure(() -> scans.proofIds(ws, List.of(scan.getId()), null, 20, null, true));
        assertThat(rows.value().getContent())
                .hasSize(count)
                .extracting(Result::getId)
                .contains(file.getId());
        assertThat(problems.value().getTotalElements()).isEqualTo(count + 1);
        assertThat(scanProblems.value()).hasSize(count + 1);
        assertThat(proofs.value()).hasSize(count).contains(file.getId());
        candidates(rows, count, List.of(ws, "{}", "{}"));
        candidates(problems, count, List.of(ws, "{}", "{}"));
        candidates(scanProblems, count, List.of(ws, scan.getId(), ws, scan.getId(), ws, ws));
        candidates(proofs, count, List.of(ws, scan.getId()));
        return List.of(rows.statements(), problems.statements(), scanProblems.statements(), proofs.statements());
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
        data.repositoryPractice(scenario, scan, true);
        var practice = filtered ? slug : null;
        int expected = filtered ? 1 : 2;
        String selected = "{" + file.getPracticeId() + "}";
        checkSlugPages(practice);
        var rows = statements.measure(() -> results.list(ws, current(practice), ResultSort.NEWEST, false, PAGE));
        var problems = statements.measure(() -> results.problems(ws, current(practice), OPEN, PAGE));
        var members = statements.measure(() -> scans.problems(scan, null, 20, open(practice)));
        var proofs = statements.measure(() ->
                scans.proofIds(ws, List.of(scan.getId()), null, 20, filtered ? file.getPracticeId() : null, true));
        var resultArgs = new ArrayList<Object>(List.of(ws, "{}", "{}"));
        var memberArgs = new ArrayList<Object>(List.of(ws, scan.getId(), ws, scan.getId(), ws, ws));
        var proofArgs = new ArrayList<Object>(List.of(ws, scan.getId()));
        if (filtered) {
            resultArgs.add(selected);
            memberArgs.add(selected);
            proofArgs.add(file.getPracticeId());
        }
        assertIndexed(rows, expected, resultArgs, "SELECT r.* FROM result");
        assertIndexed(problems, expected, resultArgs, "SELECT child.*");
        assertIndexed(members, expected, memberArgs, "SELECT x.*");
        assertIndexed(proofs, expected, proofArgs, "SELECT DISTINCT r.id,r.id::text");
        if (!filtered) {
            var history = statements.measure(
                    () -> results.forDevelopersSince(ws, List.of(account), Instant.EPOCH, true, false));
            assertIndexed(
                    history,
                    1,
                    List.of(ws, account, Timestamp.from(Instant.EPOCH)),
                    "SELECT r.id,r.workspace_id,r.review_id");
            var staff = ResultQueryFilter.ALL.forStaff(TeamContent.NONE);
            var all = statements.measure(() -> results.list(ws, staff, ResultSort.NEWEST, false, PAGE));
            assertThat(all.sql()).noneMatch(sql -> sql.contains(PINS) || sql.contains("FROM practice "));
            assertIndexed(sql(all, "SELECT r.* FROM result"));
        }
    }

    private void checkSlugPages(@Nullable String practice) {
        var filter = new ReviewFilterParams(null, null, null, null, practice, null, null, null, null, null, null);
        var reviewsPage = statements.measure(() -> scans.search(ws, filter, null, account, TeamContent.NONE, PAGE));
        var items =
                statements.measure(() -> scans.items(scan, null, 20, new ItemFilter(practice, null, null, null, null)));
        String lookup = "SELECT p.id FROM practice p";
        if (practice != null) {
            var absent = new SqlParameterValue(Types.VARCHAR, null);
            var args = List.of(ws, practice, practice, absent, absent);
            String query = sql(reviewsPage, lookup);
            assertThat(sql(items, lookup)).isEqualTo(query);
            var matches = jdbc.queryForList(query, Long.class, args.toArray());
            assertThat(matches).containsExactly(file.getPracticeId());
            assertIndexed(query);
        } else {
            assertThat(reviewsPage.sql()).noneMatch(query -> query.contains(lookup));
            assertThat(items.sql()).noneMatch(query -> query.contains(lookup));
        }
        assertIndexed(sql(reviewsPage, "SELECT q.* FROM review q"));
        assertIndexed(sql(items, "AS problem_count FROM review_item"));
    }

    private void candidates(SqlStatementCounter.Measurement<?> read, int expected, List<?> args) {
        assertThat(sql(read, PINS)).contains("LIMIT " + (MAX_CANDIDATE_PINS + 1));
        assertThat(pins(read, args))
                .hasSize(expected)
                .hasSizeLessThanOrEqualTo(MAX_CANDIDATE_PINS)
                .doesNotHaveDuplicates()
                .contains(Objects.requireNonNull(file.getPracticeVersionId()));
    }

    private List<Long> pins(SqlStatementCounter.Measurement<?> read, List<?> args) {
        return jdbc.queryForList(sql(read, PINS), Long.class, args.toArray()).stream()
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
