package de.tum.cit.aet.hephaestus.reviews.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.practices.contract.PracticeLevel;
import de.tum.cit.aet.hephaestus.practices.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.practices.version.PracticeDefinition;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.practices.version.ReviewOn;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewContentState;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewCoverageDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewCoverageFileDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewCoveragePracticeDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewExcludedFileDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewFileCoverageDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewItemCountsDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewPairDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewPairStatus;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.review.model.ReviewItem;
import de.tum.cit.aet.hephaestus.reviews.review.report.ScanReportService;
import de.tum.cit.aet.hephaestus.reviews.scan.ScanReportTestData;
import de.tum.cit.aet.hephaestus.reviews.spi.CandidateRefusal;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.testconfig.AccountFixtures;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.QueryPlans;
import de.tum.cit.aet.hephaestus.testconfig.SqlReadMeasurement;
import de.tum.cit.aet.hephaestus.work.item.Item;
import de.tum.cit.aet.hephaestus.work.item.ItemRepository;
import de.tum.cit.aet.hephaestus.work.spi.ItemExclusionReason;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.MembershipService;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.spi.ReviewAudience;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.assertj.core.groups.Tuple;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.reactive.server.WebTestClient;
import tools.jackson.databind.json.JsonMapper;

/**
 * Coverage by file (REVIEWS-CONTRACT § Coverage by file): what became of each planned pair, file by file, and who may
 * read it. Each test asserts on the review it wrote.
 */
class ReviewFileCoverageIntegrationTest extends BaseIntegrationTest {
    private static final ItemKind REPOSITORY = new ItemKind("scm.repository");

    @Autowired
    private ReviewFileCoverageService coverage;

    @Autowired
    private ReviewSummaryQueryService summaries;

    @Autowired
    private PracticeVersionService versions;

    @Autowired
    private ScanReportTestData scans;

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private TeamStorageData teams;

    @Autowired
    private ReviewItemRepository members;

    @Autowired
    private ItemRepository items;

    @Autowired
    private ReviewRepository reviews;

    @Autowired
    private ScanReportService scanReports;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private MembershipService memberships;

    @Autowired
    private SqlReadMeasurement reads;

    @Autowired
    private QueryPlans plans;

    @Autowired
    private WebTestClient http;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private JsonMapper json;

    private ScanReportTestData.Scenario scenario;
    private Workspace workspace;
    private long owner;
    private String practice;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        scenario = scans.scenario();
        workspace = scenario.owner().workspace();
        teams.teamMentoring(workspace, true);
        owner = Objects.requireNonNull(scenario.owner().account().getId());
        practice = scenario.owner().practice().getSlug();
    }

    @Test
    void shouldListEachFileWithAJudgedReusedWithheldAndListedPairWhileTheReviewIsOpen() {
        var earlier = scans.scan(scenario, ReviewStatus.COMPLETE, Instant.now().minusSeconds(120));
        var reusable = scans.result(scenario, earlier);
        var scan = scans.scan(scenario, ReviewStatus.RUNNING, Instant.now());
        reuse(scan, Objects.requireNonNull(scenario.file().getId()), reusable.getId());
        long withheld = file("src/b/Withheld.java");
        long listed = file("src/a/Listed.java");
        pair(scan, withheld);
        pair(scan, listed);
        withhold(scan, withheld, "QUOTE_UNVERIFIED");

        var judged = read(earlier, owner);
        assertThat(judged.files())
                .containsExactly(file("src/Main.java", ReviewPairStatus.JUDGED, null, reusable.getId()));
        var open = read(scan, owner);

        assertThat(open.contentState()).isEqualTo(ReviewContentState.SHOWN);
        assertThat(open.status()).isEqualTo(ReviewStatus.RUNNING);
        assertThat(open.files())
                .containsExactly(
                        file("src/Main.java", ReviewPairStatus.REUSED, null, reusable.getId()),
                        file("src/a/Listed.java", ReviewPairStatus.LISTED, null, null),
                        file("src/b/Withheld.java", ReviewPairStatus.WITHHELD, "QUOTE_UNVERIFIED", null));
        assertThat(open.fileCount()).isEqualTo(3);
        assertThat(open.truncated()).isFalse();
        assertThat(open.practices())
                .containsExactly(new ReviewCoveragePracticeDTO(
                        practice,
                        Objects.requireNonNull(
                                scenario.owner().practice().getCurrentVersion().getName()),
                        PracticeLevel.MEMBER,
                        new ReviewItemCountsDTO(3, 1, 1, 1, 0),
                        null));
    }

    @Test
    void shouldGiveARefusalOnlyWhereTheScanKeptNoObservation() {
        var earlier = scans.scan(scenario, ReviewStatus.COMPLETE, Instant.now().minusSeconds(120));
        var reusable = scans.result(scenario, earlier);
        var scan = scans.scan(scenario, ReviewStatus.RUNNING, Instant.now());
        long refused = file("src/Refused.java");
        long unread = file("src/Unread.java");
        pair(scan, refused);
        pair(scan, unread);
        withhold(scan, unread, "NOT_RUN");
        assertThat(refusals(scan, null)).isEmpty();

        withhold(scan, refused, CandidateRefusal.QUOTE_UNVERIFIED.wireValue());
        assertThat(refusals(scan, null)).containsExactly(CandidateRefusal.QUOTE_UNVERIFIED.wireValue());
        assertThat(refusals(scan, refused)).containsExactly(CandidateRefusal.QUOTE_UNVERIFIED.wireValue());
        // Another file's refusal is no reason for a file that produced no observation.
        assertThat(refusals(scan, unread)).isEmpty();
        assertThat(refusals(scan, scenario.file().getId())).isEmpty();

        // The practice kept an observation of one file, and the refused file keeps its own reason.
        reuse(scan, Objects.requireNonNull(scenario.file().getId()), reusable.getId());
        assertThat(refusals(scan, null)).isEmpty();
        assertThat(refusals(scan, refused)).containsExactly(CandidateRefusal.QUOTE_UNVERIFIED.wireValue());
    }

    private Collection<String> refusals(Review scan, @Nullable Long item) {
        return members.candidateRefusals(id(), List.of(scan.getId()), item)
                .getOrDefault(scan.getId(), Map.of())
                .values();
    }

    @Test
    void shouldReadAPairStillPlannedWhenTheReviewClosedAsNotReviewedAndKeepWithheldApart() {
        var scan = scans.scan(scenario, ReviewStatus.RUNNING, Instant.now());
        long withheld = file("src/Withheld.java");
        pair(scan, withheld);
        withhold(scan, withheld, "QUOTE_UNVERIFIED");
        scans.terminal(scan, ReviewStatus.CANCELLED, ReviewStopReason.CANCELLED);

        var closed = read(scan, owner);

        assertThat(closed.status()).isEqualTo(ReviewStatus.CANCELLED);
        assertThat(closed.files())
                .containsExactly(
                        file("src/Main.java", ReviewPairStatus.NOT_REVIEWED, "CANCELLED", null),
                        file("src/Withheld.java", ReviewPairStatus.WITHHELD, "QUOTE_UNVERIFIED", null));
        assertThat(closed.practices().getFirst().counts()).isEqualTo(new ReviewItemCountsDTO(2, 0, 0, 1, 1));
    }

    @Test
    void shouldShowTheSinglePairOfAnItemLevelPracticeAsARowAndNoFile() {
        var submitted = teamItemReview();

        var shown =
                coverage.coverage(submitted.workspaceId(), submitted.review().getId(), submitted.member());
        var review = submitted.review();
        var stop = review.getStopReason();

        assertThat(shown.contentState()).isEqualTo(ReviewContentState.SHOWN);
        assertThat(shown.files()).isEmpty();
        assertThat(shown.fileCount()).isZero();
        var row = shown.practices().getFirst();
        assertThat(row.level()).isEqualTo(PracticeLevel.ITEM);
        assertThat(review.getStatus().isTerminal())
                .as("the fixture's review is closed")
                .isTrue();
        assertThat(row.item())
                .isEqualTo(new ReviewPairDTO(
                        submitted.practiceSlug(),
                        ReviewPairStatus.NOT_REVIEWED,
                        stop == null ? null : stop.name(),
                        null));
    }

    @Test
    void shouldCountAScanPracticeAtItsStoredLevelAndShowItsRepositoryPairAsTheItemRow() {
        var scan = scans.scan(scenario, ReviewStatus.RUNNING, Instant.now());
        var repositoryPractice = versions.create(new PracticeVersionService.NewPractice(
                id(), "repository-ci", REPOSITORY, repositoryDefinition(), null, 0, owner));
        jdbc.sql("""
            INSERT INTO review_practice(review_id, workspace_id, practice_id, practice_version_id, status, level)
            VALUES (:review, :ws, :practice, :version, 'READY', 'ITEM')\
            """)
                .param("review", scan.getId())
                .param("ws", id())
                .param("practice", repositoryPractice.getId())
                .param("version", repositoryPractice.getCurrentVersion().getId())
                .update();
        members.saveAndFlush(ReviewItem.builder()
                .workspaceId(id())
                .reviewId(scan.getId())
                .practiceId(Objects.requireNonNull(repositoryPractice.getId()))
                .itemId(Objects.requireNonNull(scenario.repository().getId()))
                .itemKind(scenario.repository().getKind().value())
                .itemPath(scenario.repository().getPath())
                .itemVersion(scan.getItemVersion())
                .detail(json.createObjectNode().putNull("developerId"))
                .build());

        var read = read(scan, owner);

        assertThat(read.files())
                .as("the repository pair is no file")
                .containsExactly(file("src/Main.java", ReviewPairStatus.LISTED, null, null));
        assertThat(read.practices())
                .extracting(
                        ReviewCoveragePracticeDTO::practiceSlug, ReviewCoveragePracticeDTO::level, row -> row.item())
                .containsExactlyInAnyOrder(
                        Tuple.tuple(practice, PracticeLevel.MEMBER, null),
                        Tuple.tuple(
                                "repository-ci",
                                PracticeLevel.ITEM,
                                new ReviewPairDTO("repository-ci", ReviewPairStatus.LISTED, null, null)));
        assertThat(summaries.summary(reload(scan.getId())).coverage())
                .as("the two levels are counted apart")
                .containsExactly(
                        new ReviewCoverageDTO(PracticeLevel.ITEM, new ReviewItemCountsDTO(1, 0, 0, 0, 0)),
                        new ReviewCoverageDTO(PracticeLevel.MEMBER, new ReviewItemCountsDTO(1, 0, 0, 0, 0)));
    }

    /** A practice of the repository itself: it names no files to scan, and no event starts it. */
    private static PracticeDefinition repositoryDefinition() {
        var fixture =
                DefinitionTestFixtures.definition(REPOSITORY, "Continuous integration", "CI runs the tests.", null);
        return new PracticeDefinition(
                fixture.name(),
                new ReviewOn(List.of(), Map.of()),
                fixture.appliesWhen(),
                fixture.about(),
                fixture.reads(),
                fixture.reviewedBy(),
                fixture.criteria(),
                fixture.script(),
                null,
                fixture.lineNotes(),
                fixture.guidance(),
                null);
    }

    @Test
    void shouldCarryEmptyListsAndNoCountsWhenTheSubmittedVersionEnded() {
        var submitted = teamItemReview();
        jdbc.sql("UPDATE team_item_version SET state = 'WITHDRAWN', title = NULL WHERE id = :id")
                .param("id", submitted.version())
                .update();

        var ended =
                coverage.coverage(submitted.workspaceId(), submitted.review().getId(), submitted.member());

        assertThat(ended.contentState()).isEqualTo(ReviewContentState.UNAVAILABLE);
        assertThat(ended.practices()).isEmpty();
        assertThat(ended.files()).isEmpty();
        assertThat(ended.excluded()).isEmpty();
        assertThat(ended.fileCount()).isNull();
        assertThat(ended.excludedCount()).isNull();
    }

    @Test
    void shouldListTheFilesThatTheInventoryLeftOutWithoutPairs() {
        var scan = scans.scan(scenario, ReviewStatus.COMPLETE, Instant.now());
        exclusions(scan, List.of("vendor/z.bin", "assets/big.png"), List.of("BINARY_FILE", "FILE_TOO_LARGE"));

        var read = read(scan, owner);

        assertThat(read.excluded())
                .containsExactly(
                        new ReviewExcludedFileDTO("assets/big.png", ItemExclusionReason.FILE_TOO_LARGE),
                        new ReviewExcludedFileDTO("vendor/z.bin", ItemExclusionReason.BINARY_FILE));
        assertThat(read.excludedCount()).isEqualTo(2);
        assertThat(read.excludedTruncated()).isFalse();
        assertThat(read.files()).extracting(ReviewCoverageFileDTO::path).containsExactly("src/Main.java");
    }

    @Test
    void shouldLeaveTheExcludedFilesUnknownOnceTheScansRawProofExpiredAndKeepItsFiles() {
        var scan = scans.scan(scenario, ReviewStatus.COMPLETE, Instant.now().minus(Duration.ofDays(3 * 365)));
        exclusions(scan, List.of("vendor/z.bin"), List.of("BINARY_FILE"));
        assertThat(scanReports.expired(reload(scan.getId())))
                .as("the scan's raw proof expired")
                .isTrue();

        var read = read(scan, owner);

        assertThat(read.contentState()).isEqualTo(ReviewContentState.SHOWN);
        // It is no longer known which files the inventory left out, so the read does not claim that none were.
        assertThat(read.excluded()).isNull();
        assertThat(read.excludedCount()).isNull();
        assertThat(read.excludedTruncated()).isNull();
        assertThat(read.files()).extracting(ReviewCoverageFileDTO::path).containsExactly("src/Main.java");
    }

    @Test
    void shouldStopEachListAtTenThousandEntriesInPathOrderAndCountTheRest() {
        var scan = scans.scan(scenario, ReviewStatus.RUNNING, Instant.now());
        int cap = ReviewFileCoverageService.CAP;
        listedFiles(scan, cap - 1);
        exclusions(scan, excludedPaths(cap), Collections.nCopies(cap, "BINARY_FILE"));

        var atCap = read(scan, owner);

        assertThat(atCap.fileCount()).isEqualTo(cap);
        assertThat(atCap.truncated()).isFalse();
        assertThat(atCap.files()).hasSize(cap);
        assertThat(atCap.files().getLast().path()).isEqualTo("src/Main.java");
        assertThat(atCap.excludedCount()).isEqualTo(cap);
        assertThat(atCap.excludedTruncated()).isFalse();
        assertThat(atCap.excluded()).hasSize(cap);

        pair(scan, file("zzz/Last.java"));
        exclusions(scan, excludedPaths(cap + 1), Collections.nCopies(cap + 1, "BINARY_FILE"));

        var overCap = read(scan, owner);

        assertThat(overCap.fileCount()).isEqualTo(cap + 1);
        assertThat(overCap.truncated()).isTrue();
        assertThat(overCap.files()).hasSize(cap);
        assertThat(overCap.files().getFirst().path()).isEqualTo("gen/00000.java");
        assertThat(overCap.files().getLast().path()).isEqualTo("src/Main.java");
        assertThat(overCap.files()).extracting(ReviewCoverageFileDTO::path).doesNotContain("zzz/Last.java");
        assertThat(overCap.excludedCount()).isEqualTo(cap + 1);
        assertThat(overCap.excludedTruncated()).isTrue();
        var excluded = Objects.requireNonNull(overCap.excluded());
        assertThat(excluded).hasSize(cap);
        assertThat(excluded.getFirst().path()).isEqualTo("ex/00000.bin");
        assertThat(excluded.getLast().path()).isEqualTo("ex/09999.bin");
    }

    /** {@code count} excluded paths {@code ex/00000.bin} on, written in reverse, so the read must sort them. */
    private static List<String> excludedPaths(int count) {
        var paths = new ArrayList<String>();
        for (int index = count - 1; index >= 0; index--) paths.add("ex/%05d.bin".formatted(index));
        return paths;
    }

    @Test
    void shouldShowATeamReviewToCurrentMembersRegardlessOfWorkspaceRole() {
        long member = account(WorkspaceRole.MEMBER);
        long admin = account(WorkspaceRole.ADMIN);
        var scan = teamScan(member, admin);
        assertUnknown(() -> coverage.coverage(id(), scan.getId(), owner));

        for (long reader : List.of(member, admin)) {
            var read = coverage.coverage(id(), scan.getId(), reader);
            assertThat(read.contentState()).isEqualTo(ReviewContentState.SHOWN);
            assertThat(read.files()).extracting(ReviewCoverageFileDTO::path).containsExactly("src/Main.java");
        }
    }

    @Test
    void shouldAnswerEveryOtherReaderOfATeamReviewAsForAnUnknownReview() {
        long member = account(WorkspaceRole.MEMBER);
        long removed = account(WorkspaceRole.MEMBER);
        long blocked = account(WorkspaceRole.MEMBER, Account.Status.BLOCKED);
        var scan = teamScan(member, removed, blocked);
        jdbc.sql("DELETE FROM project_team_member WHERE team_id = :team AND account_id = :account")
                .param("team", Objects.requireNonNull(scan.getAudienceTeamId()))
                .param("account", removed)
                .update();
        var other = data.scenario();
        teams.teamMentoring(other.workspace(), true);
        long otherWorkspace = Objects.requireNonNull(other.workspace().getId());
        long otherAdmin = account(other.workspace(), WorkspaceRole.ADMIN, Account.Status.ACTIVE);

        for (long reader : List.of(account(WorkspaceRole.MEMBER), removed, blocked))
            assertUnknown(() -> coverage.coverage(id(), scan.getId(), reader));
        assertUnknown(() -> coverage.coverage(id(), UUID.randomUUID(), member));
        assertUnknown(() -> coverage.coverage(id(), UUID.randomUUID(), owner));
        assertUnknown(() -> coverage.coverage(otherWorkspace, scan.getId(), otherAdmin));
        assertUnknown(() -> coverage.coverage(otherWorkspace, scan.getId(), member));
    }

    @Test
    void shouldAnswerMembersOfARemovedTeamAsForAnUnknownReview() {
        long member = account(WorkspaceRole.MEMBER);
        var scan = teamScan(member, owner);
        jdbc.sql("UPDATE project_team SET removed_at = now() WHERE id = :team")
                .param("team", Objects.requireNonNull(scan.getAudienceTeamId()))
                .update();

        for (long reader : List.of(member, owner, account(WorkspaceRole.ADMIN)))
            assertUnknown(() -> coverage.coverage(id(), scan.getId(), reader));
    }

    @Test
    void shouldAnswerAReviewOfAnotherWorkspaceAsUnknownWhenItIsNotATeamReview() {
        var scan = scans.scan(scenario, ReviewStatus.RUNNING, Instant.now());
        var other = data.scenario();
        long otherAdmin = account(other.workspace(), WorkspaceRole.ADMIN, Account.Status.ACTIVE);

        assertUnknown(
                () -> coverage.coverage(Objects.requireNonNull(other.workspace().getId()), scan.getId(), otherAdmin));
    }

    @Test
    void shouldNameTheObservationOfATeamReviewOnlyWhenTheGuardAdmitsIt() {
        long member = account(WorkspaceRole.MEMBER);
        var earlier = scans.scan(scenario, ReviewStatus.COMPLETE, Instant.now().minusSeconds(120));
        var reusable = scans.result(scenario, earlier);
        var scan = scans.scan(scenario, ReviewStatus.RUNNING, Instant.now());
        reuse(scan, Objects.requireNonNull(scenario.file().getId()), reusable.getId());
        var rows = new TeamReviewRows(jdbc);
        UUID team = rows.team(id(), member);
        audience(scan, team);
        assertUnknown(() -> coverage.coverage(id(), scan.getId(), owner));
        rows.join(id(), team, owner);

        // The reused observation is of a review without a team, which the guard never admits for a team review.
        for (long reader : List.of(member, owner))
            assertThat(coverage.coverage(id(), scan.getId(), reader).files())
                    .containsExactly(file("src/Main.java", ReviewPairStatus.REUSED, null, null));

        audience(earlier, team);

        for (long reader : List.of(member, owner))
            assertThat(coverage.coverage(id(), scan.getId(), reader).files())
                    .containsExactly(file("src/Main.java", ReviewPairStatus.REUSED, null, reusable.getId()));
    }

    @Test
    void shouldNameTheJudgedObservationOfATeamReviewToAReaderTheGuardAdmits() {
        long member = account(WorkspaceRole.MEMBER);
        var scan = scans.scan(scenario, ReviewStatus.RUNNING, Instant.now());
        var judged = scans.result(scenario, scan);
        var rows = new TeamReviewRows(jdbc);
        UUID team = rows.team(id(), member);
        audience(scan, team);
        long admin = account(WorkspaceRole.ADMIN);
        assertUnknown(() -> coverage.coverage(id(), scan.getId(), owner));
        assertUnknown(() -> coverage.coverage(id(), scan.getId(), admin));
        rows.join(id(), team, admin);

        for (long reader : List.of(member, admin))
            assertThat(coverage.coverage(id(), scan.getId(), reader).files())
                    .containsExactly(file("src/Main.java", ReviewPairStatus.JUDGED, null, judged.getId()));
    }

    @Test
    void shouldServeTheRouteToTheWorkspaceStaffOnly() {
        long member = account(WorkspaceRole.MEMBER);
        var shown = scans.scan(scenario, ReviewStatus.RUNNING, Instant.now());
        var team = teamScan(member);

        route(shown.getId(), owner)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.reviewId")
                .isEqualTo(shown.getId().toString())
                .jsonPath("$.contentState")
                .isEqualTo("SHOWN")
                .jsonPath("$.files[0].path")
                .isEqualTo("src/Main.java")
                .jsonPath("$.files[0].pairs[0].status")
                .isEqualTo("LISTED");
        route(team.getId(), owner).expectStatus().isNotFound().expectBody(Void.class);
        new TeamReviewRows(jdbc).join(id(), Objects.requireNonNull(team.getAudienceTeamId()), owner);
        route(team.getId(), owner).expectStatus().isOk().expectBody(Void.class);
        // The route is for the workspace's staff; a member reads a team review through the member routes.
        for (var review : List.of(shown.getId(), team.getId(), UUID.randomUUID()))
            route(review, member).expectStatus().isForbidden().expectBody(Void.class);
        route(UUID.randomUUID(), owner).expectStatus().isNotFound().expectBody(Void.class);
    }

    @Test
    void shouldReadOneFileAndFiveThousandFilesOfATeamReviewInTheSameStatements() {
        long member = account(WorkspaceRole.MEMBER);
        var scan = scans.scan(scenario, ReviewStatus.RUNNING, Instant.now());
        scans.result(scenario, scan);
        audience(scan, new TeamReviewRows(jdbc).team(id(), member));

        coverage.coverage(id(), scan.getId(), member);
        var one = reads.measure(() -> coverage.coverage(id(), scan.getId(), member));
        assertThat(one.value().fileCount()).isOne();
        listedFiles(scan, 4_999);
        var many = reads.measure(() -> coverage.coverage(id(), scan.getId(), member));

        assertThat(many.value().fileCount()).isEqualTo(5_000);
        assertThat(many.cost().statements())
                .as("one=%s, many=%s", one.cost(), many.cost())
                .isEqualTo(one.cost().statements());
        assertThat(plans.fullScans(many.sql())).isEmpty();
    }

    private ReviewFileCoverageDTO read(Review review, long reader) {
        return coverage.coverage(id(), review.getId(), reader);
    }

    private WebTestClient.ResponseSpec route(UUID review, long reader) {
        return http.get()
                .uri("/workspaces/{slug}/practices/reviews/{review}/coverage", workspace.getWorkspaceSlug(), review)
                .headers(headers -> headers.setBearerAuth("mock-jwt-member-" + reader))
                .exchange();
    }

    private static void assertUnknown(Runnable read) {
        assertThatThrownBy(read::run).isInstanceOf(EntityNotFoundException.class);
    }

    private ReviewCoverageFileDTO file(
            String path, ReviewPairStatus status, @Nullable String reason, @Nullable UUID resultId) {
        return new ReviewCoverageFileDTO(path, List.of(new ReviewPairDTO(practice, status, reason, resultId)));
    }

    /**
     * A closed scan of the scenario with a pair on its file, read by {@code readers} as the members of its team. It is
     * closed, so a test can also start the workspace's one running scan.
     */
    private Review teamScan(long... readers) {
        var scan = scans.scan(scenario, ReviewStatus.COMPLETE, Instant.now().minusSeconds(60));
        UUID team = teams.team(workspace, readers);
        audience(scan, team);
        return reload(scan.getId());
    }

    /** Rewrites the seeded scan into the one a team's setup creates: a review keeps the audience it was created with. */
    private void audience(Review review, UUID team) {
        new TeamReviewRows(jdbc).audience(review.getId(), "REPOSITORY_COMMIT", ReviewAudience.TEAM, team);
    }

    private long file(String path) {
        var file = new Item();
        file.setWorkspaceId(id());
        file.setKind(new ItemKind("scm.file"));
        file.setParentId(scenario.repository().getId());
        file.setPath(path);
        file.setCreatedAt(Instant.now());
        return Objects.requireNonNull(items.saveAndFlush(file).getId());
    }

    private void pair(Review scan, long itemId) {
        var workItem =
                items.findByIdAndWorkspaceId(itemId, scan.getWorkspaceId()).orElseThrow();
        members.saveAndFlush(ReviewItem.builder()
                .workspaceId(scan.getWorkspaceId())
                .reviewId(scan.getId())
                .practiceId(scenario.owner().practice().getId())
                .itemId(itemId)
                .itemKind(workItem.getKind().value())
                .itemPath(workItem.getPath())
                .itemVersion(ScanReportTestData.version())
                .detail(json.createObjectNode().putNull("developerId"))
                .build());
    }

    private ReviewItem member(Review scan, long itemId) {
        return members.findByWorkspaceIdAndReviewIdAndPracticeIdAndItemId(
                        scan.getWorkspaceId(),
                        scan.getId(),
                        scenario.owner().practice().getId(),
                        itemId)
                .orElseThrow();
    }

    private void withhold(Review scan, long itemId, String reason) {
        var member = member(scan, itemId);
        member.withhold(reason);
        members.saveAndFlush(member);
    }

    private void reuse(Review scan, long itemId, UUID result) {
        var member = member(scan, itemId);
        member.reuse(result);
        members.saveAndFlush(member);
    }

    /** {@code count} more files named {@code gen/00000.java} on, each with a listed pair, in two statements. */
    private void listedFiles(Review scan, int count) {
        jdbc.sql("""
            INSERT INTO item(workspace_id, kind, parent_id, path, created_at)
            SELECT :ws, 'scm.file', :repository, 'gen/' || lpad(CAST(g AS text), 5, '0') || '.java', now()
            FROM generate_series(0, :last) g
            """)
                .param("ws", id())
                .param("repository", scenario.repository().getId())
                .param("last", count - 1)
                .update();
        jdbc.sql("""
            INSERT INTO review_item(review_id, workspace_id, practice_id, item_id,item_kind,item_path, item_version, state, detail)
            SELECT :review, :ws, :practice, i.id,i.kind,i.path, :version, 'LISTED', '{"developerId":null}'::jsonb
            FROM item i WHERE i.workspace_id = :ws AND i.parent_id = :repository AND i.path LIKE 'gen/%'
            """)
                .param("review", scan.getId())
                .param("ws", id())
                .param("practice", scenario.owner().practice().getId())
                .param("version", ScanReportTestData.version())
                .param("repository", scenario.repository().getId())
                .update();
    }

    /** Records the inventory's exclusions as the scan store writes them: path, reason, item id and size. */
    private void exclusions(Review scan, List<String> paths, List<String> reasons) {
        var excluded = json.createArrayNode();
        for (int index = 0; index < paths.size(); index++)
            excluded.addObject()
                    .put("itemId", Integer.toString(index + 1))
                    .put("path", paths.get(index))
                    .put("reason", reasons.get(index))
                    .put("sizeBytes", 2_097_153);
        jdbc.sql("UPDATE review SET inventory_receipt = inventory_receipt || jsonb_build_object('exclusions',"
                        + " CAST(:excluded AS jsonb)) WHERE id = :id AND workspace_id = :ws")
                .param("excluded", json.writeValueAsString(excluded))
                .param("id", scan.getId())
                .param("ws", id())
                .update();
    }

    private Review reload(UUID review) {
        return reviews.findByIdAndWorkspaceId(review, id()).orElseThrow();
    }

    /**
     * A team review of a submitted version in a workspace of its own, with one listed ITEM-level pair, read by a
     * current member of its team.
     */
    private SubmittedReview teamItemReview() {
        var own = data.scenario();
        var course = own.workspace();
        teams.teamMentoring(course, true);
        long member = account(course, WorkspaceRole.MEMBER, Account.Status.ACTIVE);
        UUID team = teams.team(course, member);
        long board = teams.teamItem(course, team, "team.board");
        long item = teams.item(course, "team.board", board);
        UUID version = teams.version(course, board, member);
        UUID result = teams.result(own, "TEAM", team, "SUBMITTED_VERSION", item, version.toString(), null);
        long workspaceId = Objects.requireNonNull(course.getId());
        UUID review = jdbc.sql("SELECT review_id FROM result WHERE id = :id")
                .param("id", result)
                .query(UUID.class)
                .single();
        return new SubmittedReview(
                workspaceId,
                reviews.findByIdAndWorkspaceId(review, workspaceId).orElseThrow(),
                member,
                version,
                own.practice().getSlug());
    }

    private record SubmittedReview(long workspaceId, Review review, long member, UUID version, String practiceSlug) {}

    private long account(WorkspaceRole role) {
        return account(role, Account.Status.ACTIVE);
    }

    private long account(WorkspaceRole role, Account.Status status) {
        return account(workspace, role, status);
    }

    private long account(Workspace in, WorkspaceRole role, Account.Status status) {
        long account = Objects.requireNonNull(
                accounts.save(AccountFixtures.withStatus("Student", status)).getId());
        memberships.createMembership(in, account, role);
        return account;
    }

    private long id() {
        return Objects.requireNonNull(workspace.getId());
    }
}
