package de.tum.cit.aet.hephaestus.integration.submission;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import de.tum.cit.aet.hephaestus.core.auth.domain.Account;
import de.tum.cit.aet.hephaestus.integration.submission.dto.TeamWorkRetentionDTO;
import de.tum.cit.aet.hephaestus.testconfig.AuditedRequestCheck;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspace.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspace.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspace.Workspace;
import de.tum.cit.aet.hephaestus.workspace.WorkspaceRepository;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.DefaultTransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The course-end replay of the erasure recovery runbook (docs/admin/erasure-recovery.mdx, § Replay the course-end
 * changes). A restore brings back the course end and the version ends of the recovery point. The runbook replays the
 * {@code team_work.retention.changed} records after the recovery point through the public routes: every dated record,
 * because a course end only moves version ends earlier, and then the workspace's last record, which alone sets the
 * course end.
 */
class TeamWorkRetentionRestoreReplayIntegrationTest extends AbstractWorkspaceIntegrationTest {

    private static final String ROUTE = "/workspaces/{slug}/admin/team-work/retention";

    private static final Pattern RECORD = Pattern.compile("team_work\\.retention\\.changed: workspaceId=(\\d+),"
            + " courseEndsOn=(\\S+), keepUntil=(\\S+), versionsShortened=(\\d+)");

    @Autowired
    private WebTestClient client;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private TeamItemVersionRepository versions;

    @Autowired
    private PlatformTransactionManager transactions;

    private final ListAppender<ILoggingEvent> logged = new ListAppender<>();

    private Workspace course;
    private Workspace other;
    private long admin;
    private long student;
    private UUID team;
    private UUID version;
    private UUID neighbourVersion;
    private Instant backupEnd;
    private Instant neighbourEnd;

    /** A record of one course-end change, as the server logs it after the commit. */
    private record Change(
            long workspaceId,
            @Nullable LocalDate courseEndsOn,
            @Nullable Instant keepUntil) {}

    @BeforeEach
    void setUp() {
        logger().addAppender(logged);
        logged.start();
        course = course("course");
        admin = member(course, "Ada Admin", WorkspaceRole.ADMIN);
        student = member(course, "Sam Student", WorkspaceRole.MEMBER);
        team = team(course, student);
        version = version(course, item(course, team), student, null);
        backupEnd = expiresAt(version);
        other = course("other");
        long neighbour = member(other, "Nia Neighbour", WorkspaceRole.MEMBER);
        neighbourVersion = version(other, item(other, team(other, neighbour)), neighbour, null);
        neighbourEnd = expiresAt(neighbourVersion);
    }

    @AfterEach
    void tearDown() {
        logger().detachAppender(logged);
    }

    /**
     * The recovery point holds a version that ends in 365 days and no course end. After it, the admin set an early course
     * end, then a later one, then cleared it. Replaying only the last record would restore the cleared setting but leave
     * the restored end. Every record restores the earliest end, and the last record the cleared setting.
     */
    @Test
    void shouldRestoreTheEarliestEndAndTheLastSettingFromEveryRecordAfterTheRecoveryPoint() {
        LocalDate early = today().plusDays(10);
        LocalDate later = today().plusDays(60);
        put(course, early);
        put(course, later);
        delete(course);
        List<Change> records = records(course);
        assertThat(records).extracting(Change::courseEndsOn).containsExactly(early, later, null);
        Instant earliest = earliestKeepUntil(records);
        assertThat(expiresAt(version)).isEqualTo(earliest);

        UUID lastOnly = restoreBackup();
        replayLastRecordOnly(records);
        assertThat(stored(course)).as("the last record restores the setting").isNull();
        assertThat(expiresAt(lastOnly))
                .as("but replaying only the last record leaves the restored end")
                .isEqualTo(backupEnd);

        UUID restored = restoreBackup();
        replay(records);
        assertRestored(restored, earliest);

        replay(records);
        assertRestored(restored, earliest);
    }

    /** Version ends do not depend on the order of the dated records; only the last record sets the course end. */
    @Test
    void shouldRestoreTheSameEndsInAnyOrderAndTheSettingFromTheLastRecord() {
        LocalDate early = today().plusDays(10);
        LocalDate later = today().plusDays(60);
        put(course, early);
        put(course, later);
        List<Change> records = records(course);

        UUID restored = restoreBackup();
        records.reversed().forEach(this::replayDated);
        apply(records.getLast());

        assertThat(expiresAt(restored)).isEqualTo(earliestKeepUntil(records));
        assertThat(stored(course)).isEqualTo(later);
        assertThat(expiresAt(neighbourVersion)).isEqualTo(neighbourEnd);
    }

    /**
     * The restored database already holds the changes before the recovery point. There, the admin set an early course
     * end, corrected it to a later one, and a team then submitted a version that ends at the later keep-until. After the
     * recovery point, the admin cleared the course end. Replaying the records from the backup on would end that version
     * at the early keep-until, which the live installation never did and which cannot be undone.
     */
    @Test
    void shouldReplayOnlyTheChangesAfterTheRecoveryPoint() {
        LocalDate early = today().plusDays(10);
        LocalDate later = today().plusDays(60);
        put(course, early);
        put(course, later);
        Instant laterEnd = Objects.requireNonNull(records(course).getLast().keepUntil());
        UUID submitted = version(course, item(course, team), student, laterEnd);
        int atRecoveryPoint = records(course).size();
        delete(course);
        List<Change> records = records(course);
        assertThat(expiresAt(submitted)).isEqualTo(laterEnd);

        UUID restored = restoreRecoveryPoint(later, laterEnd);
        replay(records.subList(atRecoveryPoint, records.size()));
        assertThat(stored(course)).isNull();
        assertThat(expiresAt(restored)).as("the live end of the version").isEqualTo(laterEnd);

        UUID fromBackup = restoreRecoveryPoint(later, laterEnd);
        replay(records);
        assertThat(expiresAt(fromBackup))
                .as("a replay from the backup on ends the version early")
                .isEqualTo(records.getFirst().keepUntil());
    }

    /**
     * The runbook checks each record's keep-until against the current keep period before any replay: add the period to
     * the course end, then one day, at the start of that day in UTC. A month end tells this apart from adding the day
     * first, which gives 2099-09-01.
     */
    @Test
    void shouldComputeTheKeepUntilOfARecordAsTheRunbookSays() {
        assertThat(read(course).keepAfterCourseEnd())
                .as("the default keep period")
                .isEqualTo("P6M");
        put(course, LocalDate.of(2099, 2, 28));

        assertThat(records(course).getFirst().keepUntil()).isEqualTo(Instant.parse("2099-08-29T00:00:00Z"));
    }

    /**
     * With a changed keep period, the runbook sets the end dates from the smallest logged keep-until by SQL, after a
     * preview of the same rows. The statements are the runbook's own: they shorten only the named workspace's available
     * versions that end later, and they never set a later end or touch an ended version.
     */
    @Test
    void shouldShortenOnlyTheLaterVersionsOfTheWorkspaceWithTheRunbookStatements() {
        put(course, today().plusDays(10));
        Instant smallest = earliestKeepUntil(records(course));
        UUID restored = restoreBackup();
        UUID alreadyEarlier = version(course, item(course, team), student, smallest.minusSeconds(86_400));
        UUID withdrawn = version(course, item(course, team), student, null);
        jdbc.update("UPDATE team_item_version SET state = 'WITHDRAWN', title = NULL WHERE id = ?", withdrawn);
        Instant withdrawnEnd = expiresAt(withdrawn);
        Instant otherEnd = expiresAt(neighbourVersion);

        List<UUID> preview = shortenAsTheRunbookSays(smallest, () -> {});

        assertThat(preview).contains(restored).doesNotContain(alreadyEarlier, withdrawn, neighbourVersion);
        assertThat(expiresAt(restored)).isEqualTo(smallest);
        assertThat(expiresAt(alreadyEarlier)).as("never a later end").isEqualTo(smallest.minusSeconds(86_400));
        assertThat(expiresAt(withdrawn)).as("an ended version").isEqualTo(withdrawnEnd);
        assertThat(expiresAt(neighbourVersion)).as("another workspace").isEqualTo(otherEnd);
    }

    /**
     * A logged keep-until can lie in the past, so a listed version can be due already. The expiry job runs on the normal
     * server during the recovery, but it skips the rows that the runbook's transaction holds. So the update still
     * reports the rows of the list, and the version ends at the keep-until; a later expiry run then ends it.
     */
    @Test
    void shouldKeepTheExpiryJobOffTheListedVersionsUntilTheRunbookCommits() {
        Instant smallest = Instant.now().minusSeconds(2 * 86_400).truncatedTo(ChronoUnit.SECONDS);
        UUID due = version(course, item(course, team), student, smallest.plusSeconds(86_400));

        List<UUID> preview = shortenAsTheRunbookSays(
                smallest,
                () -> new TransactionTemplate(
                                transactions,
                                new DefaultTransactionDefinition(TransactionDefinition.PROPAGATION_REQUIRES_NEW))
                        .executeWithoutResult(status -> versions.expireDue(1_000)));

        assertThat(preview).contains(due);
        assertThat(state(due)).as("the expiry job skipped the listed version").isEqualTo("AVAILABLE");
        assertThat(expiresAt(due)).isEqualTo(smallest);
        versions.expireDue(1_000);
        assertThat(state(due)).isEqualTo("EXPIRED");
    }

    /**
     * The sub-step 7 statements as the runbook runs them: one transaction that locks and lists the versions, then
     * shortens them, and commits only when the update reports the rows of the list. {@code meanwhile} runs between the
     * two statements.
     */
    private List<UUID> shortenAsTheRunbookSays(Instant keepUntil, Runnable meanwhile) {
        return Objects.requireNonNull(new TransactionTemplate(transactions).execute(status -> {
            List<UUID> listed = jdbc.query(
                    "SELECT id FROM team_item_version WHERE workspace_id = ? AND state = 'AVAILABLE' AND expires_at > ?"
                            + " ORDER BY id FOR NO KEY UPDATE",
                    (rs, row) -> rs.getObject(1, UUID.class),
                    id(course),
                    Timestamp.from(keepUntil));
            meanwhile.run();
            int shortened = jdbc.update(
                    "UPDATE team_item_version SET expires_at = ?"
                            + " WHERE workspace_id = ? AND state = 'AVAILABLE' AND expires_at > ?",
                    Timestamp.from(keepUntil),
                    id(course),
                    Timestamp.from(keepUntil));
            assertThat(shortened).as("the update reports the rows of the list").isEqualTo(listed.size());
            return listed;
        }));
    }

    private String state(UUID id) {
        return Objects.requireNonNull(
                jdbc.queryForObject("SELECT state FROM team_item_version WHERE id = ?", String.class, id));
    }

    private void assertRestored(UUID restored, Instant earliest) {
        assertThat(stored(course)).isNull();
        assertThat(expiresAt(restored)).isEqualTo(earliest);
        assertThat(expiresAt(neighbourVersion)).isEqualTo(neighbourEnd);
        assertThat(stored(other)).isNull();
    }

    /** The runbook: every dated record, in any order, then the workspace's last record again. */
    private void replay(List<Change> records) {
        records.forEach(this::replayDated);
        apply(records.getLast());
    }

    /** A replay of only the workspace's last record, which misses the earlier, shorter ends. */
    private void replayLastRecordOnly(List<Change> records) {
        apply(records.getLast());
        // The last record is a clear, and the restored workspace has no course end to clear: nothing changes.
        AuditedRequestCheck.acceptUnchanged(TeamWorkRetentionController.class, "clear");
    }

    private void replayDated(Change record) {
        if (record.courseEndsOn() != null) apply(record);
    }

    private void apply(Change record) {
        LocalDate courseEndsOn = record.courseEndsOn();
        if (courseEndsOn == null) delete(course);
        else put(course, courseEndsOn);
    }

    /**
     * The team work as the recovery point holds it: no course end, and the version with its first end. A version's end
     * only moves earlier, also in a test, so the restored version is a row of its own with the restored end.
     */
    private UUID restoreBackup() {
        jdbc.update("DELETE FROM team_work_retention WHERE workspace_id = ?", id(course));
        return version(course, item(course, team), student, backupEnd);
    }

    /** The team work as a recovery point holds it: this course end, and a version with this end. */
    private UUID restoreRecoveryPoint(LocalDate courseEndsOn, Instant versionEnd) {
        jdbc.update("DELETE FROM team_work_retention WHERE workspace_id = ?", id(course));
        jdbc.update(
                "INSERT INTO team_work_retention(workspace_id, course_ends_on, updated_at) VALUES (?, ?, now())",
                id(course),
                courseEndsOn);
        return version(course, item(course, team), student, versionEnd);
    }

    private List<Change> records(Workspace workspace) {
        List<Change> records = new ArrayList<>();
        for (ILoggingEvent event : logged.list) {
            var match = RECORD.matcher(event.getFormattedMessage());
            if (!match.find() || Long.parseLong(match.group(1)) != id(workspace)) continue;
            records.add(new Change(
                    id(workspace),
                    match.group(2).equals("null") ? null : LocalDate.parse(match.group(2)),
                    match.group(3).equals("null") ? null : Instant.parse(match.group(3))));
        }
        return records;
    }

    private static Instant earliestKeepUntil(List<Change> records) {
        return records.stream()
                .map(Change::keepUntil)
                .filter(Objects::nonNull)
                .min(Comparator.naturalOrder())
                .orElseThrow();
    }

    private void put(Workspace workspace, LocalDate courseEndsOn) {
        Map<String, Object> body = new HashMap<>();
        body.put("courseEndsOn", courseEndsOn.toString());
        body.put("confirm", true);
        client.put()
                .uri(ROUTE, workspace.getWorkspaceSlug())
                .headers(headers -> headers.setBearerAuth(token(admin)))
                .bodyValue(body)
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(Void.class);
    }

    private void delete(Workspace workspace) {
        client.delete()
                .uri(ROUTE, workspace.getWorkspaceSlug())
                .headers(headers -> headers.setBearerAuth(token(admin)))
                .exchange()
                .expectStatus()
                .isNoContent()
                .expectBody(Void.class);
    }

    private TeamWorkRetentionDTO read(Workspace workspace) {
        return Objects.requireNonNull(client.get()
                .uri(ROUTE, workspace.getWorkspaceSlug())
                .headers(headers -> headers.setBearerAuth(token(admin)))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(TeamWorkRetentionDTO.class)
                .returnResult()
                .getResponseBody());
    }

    private Workspace course(String name) {
        Workspace workspace = WorkspaceTestFixtures.activeWorkspace(
                name + "-" + UUID.randomUUID().toString().substring(0, 8));
        workspace.setPublicActivityEnabled(false);
        Workspace saved = workspaces.save(workspace);
        jdbc.update("UPDATE workspace SET team_mentor_enabled = true WHERE id = ?", saved.getId());
        return saved;
    }

    private long member(Workspace workspace, String name, WorkspaceRole role) {
        long account = id(persistAccount(name));
        workspaceMembershipService.createMembership(workspace, account, role);
        return account;
    }

    private UUID team(Workspace workspace, long member) {
        UUID team = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO project_team(id, workspace_id, name, created_at) VALUES (?, ?, 'Cups', now())",
                team,
                id(workspace));
        jdbc.update(
                "INSERT INTO project_team_member(id, workspace_id, team_id, account_id, joined_at)"
                        + " VALUES (gen_random_uuid(), ?, ?, ?, now())",
                id(workspace),
                team,
                member);
        return team;
    }

    private long item(Workspace workspace, UUID team) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "INSERT INTO team_item(workspace_id, team_id, kind, created_at) VALUES (?, ?, 'team.board', now())"
                        + " RETURNING id",
                Long.class,
                id(workspace),
                team));
    }

    /**
     * A version that ends 365 days after its submission, as a version without a course end does, or at {@code endsAt}.
     */
    private UUID version(Workspace workspace, long item, long submitter, @Nullable Instant endsAt) {
        UUID created = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO team_item_version(id, workspace_id, item_id, sequence_number, submitted_by, submitted_at,"
                        + " request_key, state, expires_at) VALUES (?, ?, ?, 1, ?, now(), gen_random_uuid(),"
                        + " 'AVAILABLE', COALESCE(?, date_trunc('second', clock_timestamp()) + interval '365 days'))",
                created,
                id(workspace),
                item,
                submitter,
                endsAt == null ? null : Timestamp.from(endsAt));
        return created;
    }

    private Instant expiresAt(UUID id) {
        return Objects.requireNonNull(jdbc.queryForObject(
                        "SELECT expires_at FROM team_item_version WHERE id = ?", Timestamp.class, id))
                .toInstant();
    }

    private @Nullable LocalDate stored(Workspace workspace) {
        List<LocalDate> dates = jdbc.query(
                "SELECT course_ends_on FROM team_work_retention WHERE workspace_id = ?",
                (rs, row) -> rs.getObject(1, LocalDate.class),
                id(workspace));
        return dates.isEmpty() ? null : dates.getFirst();
    }

    private static Logger logger() {
        return (Logger) LoggerFactory.getLogger(TeamWorkRetentionService.class);
    }

    private static LocalDate today() {
        return LocalDate.now(ZoneOffset.UTC);
    }

    private static long id(Workspace workspace) {
        return Objects.requireNonNull(workspace.getId());
    }

    private static long id(Account account) {
        return Objects.requireNonNull(account.getId());
    }

    private static String token(long account) {
        return "mock-jwt-member-" + account;
    }
}
