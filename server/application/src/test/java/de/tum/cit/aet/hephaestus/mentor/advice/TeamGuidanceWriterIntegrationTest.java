package de.tum.cit.aet.hephaestus.mentor.advice;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.mentor.adapter.privacy.TeamAdvicePersonDataCatalog;
import de.tum.cit.aet.hephaestus.mentor.spi.TeamGuidanceReads;
import de.tum.cit.aet.hephaestus.mentor.spi.TeamGuidanceReads.State;
import de.tum.cit.aet.hephaestus.mentor.spi.TeamGuidanceWrites;
import de.tum.cit.aet.hephaestus.mentor.spi.TeamGuidanceWrites.Prior;
import de.tum.cit.aet.hephaestus.mentor.spi.TeamGuidanceWrites.Reason;
import de.tum.cit.aet.hephaestus.mentor.spi.TeamGuidanceWrites.Receipt;
import de.tum.cit.aet.hephaestus.mentor.spi.TeamGuidanceWrites.Receipt.Refused;
import de.tum.cit.aet.hephaestus.mentor.spi.TeamGuidanceWrites.Receipt.Stale;
import de.tum.cit.aet.hephaestus.mentor.spi.TeamGuidanceWrites.Receipt.Written;
import de.tum.cit.aet.hephaestus.mentor.spi.TeamGuidanceWrites.ResultSource;
import de.tum.cit.aet.hephaestus.mentor.spi.TeamGuidanceWrites.RetireReason;
import de.tum.cit.aet.hephaestus.mentor.spi.TeamGuidanceWrites.Sources;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.review.TeamStorageData;
import de.tum.cit.aet.hephaestus.reviews.spi.Results;
import de.tum.cit.aet.hephaestus.testconfig.AccountFixtures;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.work.spi.SubmittedVersions;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.MembershipService;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceLifecycleService;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import javax.sql.DataSource;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The seal path's writer of team guidance (WRITER-DESIGN § 4): one test per row. Each write runs as the seal does: in
 * one transaction that first holds the workspace row, the source versions and the source results.
 */
class TeamGuidanceWriterIntegrationTest extends BaseIntegrationTest {

    private static final String TEXT = "Agree who returns the cups before the demo.";
    private static final String KEY = "hashtextextended('team-redaction', 0)";
    private static final Instant BEFORE = Instant.now().minus(Duration.ofHours(3));

    @Autowired
    private TeamGuidanceWrites writer;

    @Autowired
    private TeamGuidanceReads reads;

    @Autowired
    private TeamAdviceRepository entries;

    @Autowired
    private SubmittedVersions versions;

    @Autowired
    private Results results;

    @Autowired
    private TeamAdvicePersonDataCatalog catalog;

    @Autowired
    private WorkspaceLifecycleService lifecycle;

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private TeamStorageData teams;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private MembershipService memberships;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private JdbcTemplate jdbc;

    /** Each session of a race gets its own thread: a lock wait would block a shared pool's worker. */
    private final ExecutorService pool = Executors.newCachedThreadPool();

    private ReviewIntegrationData.Scenario scenario;
    private Workspace course;
    private long ws;
    private long practice;
    private long student;
    private UUID team;
    private long board;
    private long item;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        scenario = data.scenario();
        course = scenario.workspace();
        teams.teamMentoring(course, true);
        ws = Objects.requireNonNull(course.getId());
        practice = Objects.requireNonNull(scenario.practice().getId());
        student = Objects.requireNonNull(accounts.save(AccountFixtures.withStatus("Student", Account.Status.ACTIVE))
                .getId());
        memberships.createMembership(course, student, WorkspaceRole.MEMBER);
        team = teams.team(course);
        teams.join(course, team, student, BEFORE);
        board = teams.teamItem(course, team, "team.board");
        item = teams.item(course, "team.board", board);
    }

    @AfterEach
    void stopThreads() {
        pool.shutdownNow();
    }

    @Test
    void shouldWriteAFirstEntryWithItsSourcesDecisionsAndTheLatestSealedReview() {
        UUID earlier = sealed(version(), Instant.now().minus(Duration.ofHours(2)));
        UUID problemVersion = version();
        UUID later = teams.resultWithProblem(
                scenario,
                "TEAM",
                team,
                "SUBMITTED_VERSION",
                item,
                problemVersion.toString(),
                null,
                Instant.now().minus(Duration.ofHours(1)));
        teams.link(course, later, team);
        UUID decision = teams.decision(course, team, problemVersion, practice, student);
        var sources = new Sources(
                List.of(source(earlier), new ResultSource(later, teams.problemOf(later), problemVersion)),
                List.of(decision));

        var written = (Written) revise(0, sources);

        assertThat(written.version()).isOne();
        assertThat(jdbc.queryForMap(
                        "SELECT state, version, latest_revision FROM team_advice WHERE id = ?", written.adviceId()))
                .containsEntry("state", "CURRENT")
                .containsEntry("version", 1L)
                .containsEntry("latest_revision", 1);
        assertThat(jdbc.queryForMap(
                        "SELECT text, review_id, cited_count, source_count FROM team_advice_revision WHERE id = ?",
                        written.latestRevisionId()))
                .containsEntry("text", TEXT)
                .containsEntry("review_id", reviewOf(later))
                .containsEntry("cited_count", 2)
                .containsEntry("source_count", 2);
        assertThat(jdbc.queryForList(
                        "SELECT result_id FROM team_advice_source WHERE revision_id = ? ORDER BY ordinal",
                        UUID.class,
                        written.latestRevisionId()))
                .containsExactly(earlier, later);
        assertThat(jdbc.queryForList(
                        "SELECT decision_id FROM team_advice_decision_source WHERE revision_id = ?",
                        UUID.class,
                        written.latestRevisionId()))
                .containsExactly(decision);
        assertThat(reads.revision(ws, team, written.latestRevisionId(), student))
                .satisfies(read -> assertThat(read.state()).isEqualTo(State.READABLE))
                .satisfies(read -> assertThat(read.text()).isEqualTo(TEXT));
    }

    @Test
    void shouldWriteTheNextRevisionWithTheCurrentVersion() {
        var sources = sources(sealed(version()));
        var first = (Written) revise(0, sources);

        var second = (Written) revise(1, sources);

        assertThat(second.version()).isEqualTo(2);
        assertThat(reads.revision(ws, team, first.latestRevisionId(), student).state())
                .isEqualTo(State.SUPERSEDED);
        assertThat(prior()).contains(new Prior(first.adviceId(), 2, 2, second.latestRevisionId()));
    }

    @Test
    void shouldWriteNothingForAStaleVersion() {
        var sources = sources(sealed(version()));
        assertThat(revise(3, sources)).isEqualTo(new Stale(0));
        assertThat(counts()).containsOnly(0L);

        revise(0, sources);
        var written = counts();

        assertThat(revise(0, sources)).isEqualTo(new Stale(1));
        assertThat(revise(5, sources)).isEqualTo(new Stale(1));
        assertThat(counts()).isEqualTo(written);
    }

    @Test
    void shouldLetOneOfTwoConcurrentRevisesOfAnEntryWriteAndTheOtherFindItStale() throws Exception {
        var sources = sources(sealed(version()));
        revise(0, sources);

        var first = paused(() -> reviseHolding(1, sources));
        assertThat(first.written().get(20, TimeUnit.SECONDS)).isInstanceOf(Written.class);
        var second = CompletableFuture.supplyAsync(() -> revise(1, sources), pool);
        awaitBlockedBy(first.backend());

        assertThat(first.commit()).isInstanceOf(Written.class);
        assertThat(second.get(20, TimeUnit.SECONDS)).isEqualTo(new Stale(2));
        assertThat(counts().get(1)).isEqualTo(2L);
    }

    @Test
    void shouldLetOneOfTwoConcurrentFirstRevisesCreateTheEntry() throws Exception {
        var sources = sources(sealed(version()));

        var first = paused(() -> reviseHolding(0, sources));
        assertThat(first.written().get(20, TimeUnit.SECONDS)).isInstanceOf(Written.class);
        var second = CompletableFuture.supplyAsync(() -> revise(0, sources), pool);
        awaitBlockedBy(first.backend());

        assertThat(first.commit()).isInstanceOf(Written.class);
        assertThat(second.get(20, TimeUnit.SECONDS)).isEqualTo(new Stale(1));
        assertThat(counts().subList(0, 2)).containsExactly(1L, 1L);
    }

    @Test
    void shouldRefuseARevisionWithoutAResultSource() {
        UUID decision = teams.decision(course, team, version(), practice, student);

        assertRefused(new Sources(List.of(), List.of(decision)), Reason.NO_SOURCES);
    }

    @Test
    void shouldRefuseASourceThatIsNoResultOfTheTeamAndPractice() {
        UUID other = teams.team(course, student);
        long otherBoard = teams.teamItem(course, other, "team.board");
        long otherItem = teams.item(course, "team.board", otherBoard);
        UUID otherVersion = teams.version(course, otherBoard, student);
        UUID ofOtherTeam =
                teams.result(scenario, "TEAM", other, "SUBMITTED_VERSION", otherItem, otherVersion.toString(), null);
        teams.link(course, ofOtherTeam, other);
        UUID result = sealed(version());
        UUID withProblem = teams.resultWithProblem(
                scenario, "TEAM", team, "SUBMITTED_VERSION", item, version().toString(), null, Instant.now());
        teams.link(course, withProblem, team);

        assertRefused(sources(ofOtherTeam), Reason.NOT_A_TEAM_RESULT);
        Receipt otherPractice = transactions.execute(
                status -> writer.revise(ws, team, practice + 10_000, TEXT, 0, sources(result), Map.of()));
        assertThat(otherPractice).isEqualTo(new Refused(Reason.NOT_A_TEAM_RESULT));
        assertRefused(
                new Sources(
                        List.of(new ResultSource(result, teams.problemOf(withProblem), observed(result))), List.of()),
                Reason.NOT_A_TEAM_RESULT);
        assertRefused(
                new Sources(List.of(new ResultSource(result, null, version())), List.of()), Reason.NOT_A_TEAM_RESULT);
    }

    @Test
    void shouldRefuseAProblemWhenItBelongsToAnotherCitedResult() {
        UUID parent = teams.resultWithProblem(
                scenario, "TEAM", team, "SUBMITTED_VERSION", item, version().toString(), null, Instant.now());
        teams.link(course, parent, team);
        UUID other = sealed(version());
        var mismatch = new ResultSource(other, teams.problemOf(parent), observed(other));

        assertRefused(new Sources(List.of(source(parent), mismatch), List.of()), Reason.NOT_A_TEAM_RESULT);
    }

    @Test
    void shouldRefuseGuidanceUntilAnIncorrectMarkIsRemoved() {
        UUID result = sealed(version());
        jdbc.update(
                "INSERT INTO result_mark(id,workspace_id,result_id,reason) VALUES(gen_random_uuid(),?,?,'Wrong label')",
                ws,
                result);
        assertRefused(sources(result), Reason.SOURCE_UNAVAILABLE);

        jdbc.update("UPDATE result_mark SET removed_at=now(), removal_reason='Checked' WHERE result_id=?", result);
        assertThat(revise(0, sources(result))).isInstanceOf(Written.class);
    }

    @Test
    void shouldRefuseASourceWhoseEvidenceIsNoLongerThere() {
        UUID ended = version();
        UUID endedResult = sealed(ended);
        jdbc.update("UPDATE team_item_version SET state = 'EXPIRED', title = NULL WHERE id = ?", ended);
        UUID expiring = version();
        UUID expiredResult = sealed(expiring);
        jdbc.update("UPDATE team_item_version SET expires_at = now() - interval '1 second' WHERE id = ?", expiring);
        UUID gone = version();
        UUID goneResult = sealed(gone);
        jdbc.update("DELETE FROM result WHERE id = ?", goneResult);
        UUID running = version();
        UUID open = teams.openResult(scenario, team, item, running.toString());
        teams.link(course, open, team);

        assertRefused(sources(endedResult), Reason.SOURCE_UNAVAILABLE);
        assertRefused(sources(expiredResult), Reason.SOURCE_UNAVAILABLE);
        assertRefused(
                new Sources(List.of(new ResultSource(goneResult, null, gone)), List.of()), Reason.SOURCE_UNAVAILABLE);
        assertRefused(
                new Sources(List.of(new ResultSource(open, null, running)), List.of()), Reason.SOURCE_UNAVAILABLE);
    }

    @Test
    void shouldRefuseADecisionThatIsNotTheLatestRecordOfTheTeam() {
        UUID version = version();
        UUID result = sealed(version);
        UUID superseded = teams.decision(course, team, version, practice, student);
        jdbc.update(
                "INSERT INTO team_decision(id, workspace_id, team_id, root_id, supersedes_id, version_id, practice_id,"
                        + " problem_identity, state, note, decided_by, decided_at) VALUES (gen_random_uuid(), ?, ?, ?,"
                        + " ?, ?, ?, 'key:a', 'ACTED_ON', 'Done', ?, now())",
                ws,
                team,
                superseded,
                superseded,
                version,
                practice,
                student);
        UUID other = teams.team(course, student);
        long otherBoard = teams.teamItem(course, other, "team.board");
        UUID ofOtherTeam = teams.decision(course, other, teams.version(course, otherBoard, student), practice, student);

        for (UUID decision : List.of(superseded, UUID.randomUUID(), ofOtherTeam))
            assertRefused(new Sources(List.of(source(result)), List.of(decision)), Reason.NOT_LATEST_DECISION);
    }

    @Test
    void shouldRefuseAWriteForATeamThatIsGone() {
        var sources = sources(sealed(version()));
        UUID elsewhere = teams.team(data.inAnotherWorkspace(scenario).workspace());

        for (UUID gone : List.of(UUID.randomUUID(), elsewhere)) {
            Receipt receipt =
                    transactions.execute(status -> writer.revise(ws, gone, practice, TEXT, 0, sources, Map.of()));
            assertThat(receipt).isEqualTo(new Refused(Reason.TEAM_GONE));
        }
        var written = (Written) revise(0, sources);
        jdbc.update("UPDATE project_team SET removed_at = now() WHERE id = ?", team);

        assertRefused(sources, Reason.TEAM_GONE);
        assertThat(retire(RetireReason.RESOLVED, written.version())).isEqualTo(new Refused(Reason.TEAM_GONE));
        assertThat(jdbc.queryForObject("SELECT state FROM team_advice WHERE id = ?", String.class, written.adviceId()))
                .isEqualTo("CURRENT");
    }

    @Test
    void shouldRefuseARevisionWhenTheVersionEndsFirst() throws Exception {
        UUID version = version();
        var sources = sources(sealed(version));

        try (var ender = session()) {
            end(ender, version);
            var revising = CompletableFuture.supplyAsync(() -> revise(0, sources), pool);
            awaitBlockedBy(backend(ender));
            ender.commit();

            assertThat(revising.get(20, TimeUnit.SECONDS)).isEqualTo(new Refused(Reason.SOURCE_UNAVAILABLE));
        }
        assertThat(counts()).containsOnly(0L);
    }

    @Test
    void shouldRedactARevisionWhenTheVersionEndsAfterIt() throws Exception {
        UUID version = version();
        var sources = sources(sealed(version));
        var revising = paused(() -> reviseHolding(0, sources));
        var written = (Written) revising.written().get(20, TimeUnit.SECONDS);

        try (var ender = session()) {
            int holder = revising.backend();
            var ending = CompletableFuture.runAsync(() -> run(() -> end(ender, version)), pool);
            awaitBlockedBy(holder);
            revising.commit();
            ending.get(20, TimeUnit.SECONDS);
            ender.commit();
        }
        assertThat(jdbc.queryForMap(
                        "SELECT text, stale_at IS NOT NULL AS stale FROM team_advice_revision WHERE id = ?",
                        written.latestRevisionId()))
                .containsEntry("text", null)
                .containsEntry("stale", true);
        assertThat(reads.revision(ws, team, written.latestRevisionId(), student).state())
                .isEqualTo(State.STALE);
    }

    @Test
    void shouldLetAPersonDataErasureWaitForARevisionAndThenRemoveItsText() throws Exception {
        var sources = sources(sealed(version()));
        var earlier = (Written) revise(0, sources);
        var later = paused(() -> reviseHolding(1, sources));
        var written = (Written) later.written().get(20, TimeUnit.SECONDS);
        var store = catalog.contributors().getFirst();
        var scope = new PersonScope(student, List.of(), List.of());

        var erasure = CompletableFuture.supplyAsync(
                () -> transactions.execute(status -> store.erase(store.select(scope), scope)), pool);
        awaitBlockedBy(later.backend(), "advisory");
        later.commit();
        erasure.get(20, TimeUnit.SECONDS);

        assertThat(text(earlier.latestRevisionId())).isNull();
        assertThat(text(written.latestRevisionId())).isNull();
    }

    @Test
    void shouldLetAWorkspacePurgeWaitForARevisionAndThenDeleteIt() throws Exception {
        var revising = paused(() -> reviseHolding(0, sources(sealed(version()))));
        var written = (Written) revising.written().get(20, TimeUnit.SECONDS);

        var purge = CompletableFuture.runAsync(() -> lifecycle.purgeWorkspace(course.getWorkspaceSlug()), pool);
        awaitBlockedBy(revising.backend());
        revising.commit();
        purge.get(30, TimeUnit.SECONDS);

        assertThat(jdbc.queryForObject("SELECT count(*) FROM team_advice WHERE id = ?", Long.class, written.adviceId()))
                .isZero();
    }

    @Test
    void shouldTakeTheRedactionLockInSharedModeForARevisionAndNotForARetire() throws Exception {
        var sources = sources(sealed(version()));
        var revising = paused(() -> reviseHolding(0, sources));
        var written = (Written) revising.written().get(20, TimeUnit.SECONDS);
        try (var other = session()) {
            assertThat(tryLock(other, "pg_try_advisory_xact_lock")).isFalse();
            assertThat(tryLock(other, "pg_try_advisory_xact_lock_shared")).isTrue();
            other.rollback();
            revising.commit();

            var retiring = paused(() -> writer.retire(ws, team, practice, RetireReason.RESOLVED, written.version()));
            assertThat(retiring.written().get(20, TimeUnit.SECONDS)).isInstanceOf(Written.class);
            assertThat(tryLock(other, "pg_try_advisory_xact_lock")).isTrue();
            other.rollback();
            retiring.commit();
        }
    }

    @Test
    void shouldRetireAnEntryForEachReason() {
        var sources = sources(sealed(version()));
        long version = ((Written) revise(0, sources)).version();

        for (var reason : RetireReason.values()) {
            var retired = (Written) retire(reason, version);
            assertThat(retired.version()).isEqualTo(version + 1);
            var entry = teamAdvice(retired.adviceId());
            assertThat(entry.getState()).isEqualTo(AdviceState.RETIRED);
            assertThat(entry.getRetireReason()).isEqualTo(reason);
            assertThat(entry.getRetiredAt()).isNotNull();
            assertThat(reads.revision(ws, team, retired.latestRevisionId(), student)
                            .state())
                    .isEqualTo(State.RETIRED);
            assertThat(reads.currentForTeam(ws, team)).isEmpty();
            version = ((Written) revise(retired.version(), sources)).version();
        }
        assertThat(teamAdvice(prior().orElseThrow().adviceId()).getRetireReason())
                .isNull();
    }

    @Test
    void shouldWriteNothingForAStaleRetireAndRepeatNothingForARetiredEntry() {
        assertThat(retire(RetireReason.RESOLVED, 0)).isEqualTo(new Stale(0));
        var written = (Written) revise(0, sources(sealed(version())));
        assertThat(retire(RetireReason.RESOLVED, 0)).isEqualTo(new Stale(1));

        var retired = (Written) retire(RetireReason.RESOLVED, 1);
        Instant at = Objects.requireNonNull(teamAdvice(written.adviceId()).getRetiredAt());

        assertThat(retire(RetireReason.NO_LONGER_APPLIES, 2))
                .isEqualTo(new Written(written.adviceId(), written.latestRevisionId(), 2));
        assertThat(teamAdvice(written.adviceId()))
                .satisfies(entry -> assertThat(entry.getVersion()).isEqualTo(retired.version()))
                .satisfies(entry -> assertThat(entry.getRetireReason()).isEqualTo(RetireReason.RESOLVED))
                .satisfies(entry -> assertThat(entry.getRetiredAt()).isEqualTo(at));
    }

    @Test
    void shouldMakeARetiredEntryCurrentAgainWithTheNextRevision() {
        var sources = sources(sealed(version()));
        revise(0, sources);
        retire(RetireReason.RESOLVED, 1);

        var revived = (Written) revise(2, sources);

        assertThat(teamAdvice(revived.adviceId()))
                .satisfies(entry -> assertThat(entry.getState()).isEqualTo(AdviceState.CURRENT))
                .satisfies(entry -> assertThat(entry.getRetireReason()).isNull())
                .satisfies(entry -> assertThat(entry.getRetiredAt()).isNull())
                .satisfies(entry -> assertThat(entry.getLatestRevision()).isEqualTo(2));
        assertThat(reads.revision(ws, team, revived.latestRevisionId(), student).state())
                .isEqualTo(State.READABLE);
    }

    private Receipt revise(long seen, Sources sources) {
        return Objects.requireNonNull(transactions.execute(status -> reviseHolding(seen, sources)));
    }

    /** The seal's own locks, then the write: workspace row, versions, then results. */
    private Receipt reviseHolding(long seen, Sources sources) {
        jdbc.query("SELECT id FROM workspace WHERE id = ? FOR SHARE", rs -> {}, ws);
        versions.holdAll(
                ws,
                team,
                sources.results().stream().map(ResultSource::versionId).toList());
        var held = results.holdForTeam(
                ws, team, sources.results().stream().map(ResultSource::resultId).toList(), List.of());
        return writer.revise(ws, team, practice, TEXT, seen, sources, held);
    }

    private Receipt retire(RetireReason reason, long seen) {
        return Objects.requireNonNull(transactions.execute(status -> writer.retire(ws, team, practice, reason, seen)));
    }

    private void assertRefused(Sources sources, Reason reason) {
        var before = counts();
        assertThat(revise(0, sources)).isEqualTo(new Refused(reason));
        assertThat(counts()).isEqualTo(before);
    }

    private Optional<Prior> prior() {
        return Objects.requireNonNull(transactions.execute(status -> writer.priorForTeam(ws, team, practice)));
    }

    /** The team's entries, revisions, sources and decision sources. */
    private List<Long> counts() {
        return List.of("team_advice", "team_advice_revision", "team_advice_source", "team_advice_decision_source")
                .stream()
                .map(table -> Objects.requireNonNull(
                        jdbc.queryForObject("SELECT count(*) FROM " + table + " WHERE team_id = ?", Long.class, team)))
                .toList();
    }

    private TeamAdvice teamAdvice(UUID id) {
        return entries.findById(id).orElseThrow();
    }

    private UUID version() {
        return teams.version(course, board, student);
    }

    private UUID sealed(UUID version) {
        return sealed(version, Instant.now());
    }

    /** A team review's result on the version, closed at {@code at}, linked to the team. */
    private UUID sealed(UUID version, Instant at) {
        UUID result = teams.result(scenario, "TEAM", team, "SUBMITTED_VERSION", item, version.toString(), null, at);
        teams.link(course, result, team);
        return result;
    }

    private Sources sources(UUID result) {
        return new Sources(List.of(source(result)), List.of());
    }

    private ResultSource source(UUID result) {
        return new ResultSource(result, null, observed(result));
    }

    private UUID observed(UUID result) {
        return Objects.requireNonNull(
                jdbc.queryForObject("SELECT CAST(item_version AS uuid) FROM result WHERE id = ?", UUID.class, result));
    }

    private UUID reviewOf(UUID result) {
        return Objects.requireNonNull(
                jdbc.queryForObject("SELECT review_id FROM result WHERE id = ?", UUID.class, result));
    }

    private @Nullable String text(UUID revision) {
        return jdbc.queryForObject("SELECT text FROM team_advice_revision WHERE id = ?", String.class, revision);
    }

    /** A write that has written and holds its transaction open until {@link Paused#commit}. */
    private record Paused(
            CompletableFuture<Integer> pid,
            CompletableFuture<Receipt> written,
            CompletableFuture<Void> release,
            CompletableFuture<Receipt> done) {
        int backend() throws Exception {
            return pid.get(20, TimeUnit.SECONDS);
        }

        Receipt commit() throws Exception {
            release.complete(null);
            return done.get(20, TimeUnit.SECONDS);
        }
    }

    private Paused paused(Supplier<Receipt> work) {
        var pid = new CompletableFuture<Integer>();
        var written = new CompletableFuture<Receipt>();
        var release = new CompletableFuture<Void>();
        var done = CompletableFuture.supplyAsync(
                () -> {
                    try {
                        return Objects.requireNonNull(transactions.execute(status -> {
                            pid.complete(jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class));
                            var receipt = work.get();
                            written.complete(receipt);
                            release.join();
                            return receipt;
                        }));
                    } catch (RuntimeException failed) {
                        pid.completeExceptionally(failed);
                        written.completeExceptionally(failed);
                        throw failed;
                    }
                },
                pool);
        return new Paused(pid, written, release, done);
    }

    private void awaitBlockedBy(int holder) {
        awaitBlockedBy(holder, null);
    }

    /**
     * Waits until a session waits for a lock that the test's own session {@code holder} holds, of {@code event} when
     * given. Another session that waits in the database does not count.
     */
    private void awaitBlockedBy(int holder, @Nullable String event) {
        await().atMost(Duration.ofSeconds(20))
                .until(() -> Objects.requireNonNull(jdbc.queryForObject(
                                "SELECT count(*) FROM pg_stat_activity WHERE datname = current_database()"
                                        + " AND wait_event_type = 'Lock' AND ? = ANY(pg_blocking_pids(pid))"
                                        + " AND (CAST(? AS text) IS NULL OR wait_event = ?)",
                                Long.class,
                                holder,
                                event,
                                event))
                        > 0);
    }

    private static int backend(Connection session) throws SQLException {
        try (var statement = session.createStatement();
                var result = statement.executeQuery("SELECT pg_backend_pid()")) {
            result.next();
            return result.getInt(1);
        }
    }

    private static void end(Connection session, UUID version) throws SQLException {
        try (var statement =
                session.prepareStatement("UPDATE team_item_version SET state = 'EXPIRED', title = NULL WHERE id = ?")) {
            statement.setObject(1, version);
            statement.executeUpdate();
        }
    }

    private static boolean tryLock(Connection session, String function) throws SQLException {
        try (var statement = session.createStatement();
                var result = statement.executeQuery("SELECT " + function + "(" + KEY + ")")) {
            result.next();
            return result.getBoolean(1);
        }
    }

    private Connection session() throws SQLException {
        var session = dataSource.getConnection();
        session.setAutoCommit(false);
        return session;
    }

    private interface SqlRun {
        void run() throws SQLException;
    }

    private static void run(SqlRun work) {
        try {
            work.run();
        } catch (SQLException failed) {
            throw new IllegalStateException(failed);
        }
    }
}
