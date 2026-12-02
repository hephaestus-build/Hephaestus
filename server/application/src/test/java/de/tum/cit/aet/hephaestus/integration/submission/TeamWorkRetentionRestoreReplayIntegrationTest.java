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
import java.time.Period;
import java.time.ZoneOffset;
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

/**
 * The course-end step of the erasure recovery runbook (docs/admin/erasure-recovery.mdx, § Check that it worked). A
 * restore brings back the course end and the version ends of the backup. The runbook replays the
 * {@code team_work.retention.changed} records since the backup through the public routes: every dated record, because
 * a course end only moves version ends earlier, and then the workspace's last record, which alone sets the course end.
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
     * The backup holds a version that ends in 365 days and no course end. After it, the admin set an early course end,
     * then a later one, then cleared it. Replaying only the last record would restore the cleared setting but leave the
     * backup's end. Every record restores the earliest end, and the last record the cleared setting.
     */
    @Test
    void shouldRestoreTheEarliestEndAndTheLastSettingFromEveryRecordSinceTheBackup() {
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
                .as("but replaying only the last record leaves the backup's end")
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
     * A record's keep-until is absolute: it holds the keep period of its time. The runbook checks it against the keep
     * period that GET reports before any replay, because a replayed PUT computes the keep-until with the current one.
     */
    @Test
    void shouldFindAChangedKeepPeriodFromTheRecordsBeforeAnyReplay() {
        put(course, today().plusDays(10));
        Change record = records(course).getFirst();
        Period current = Period.parse(read(course).keepAfterCourseEnd());

        assertThat(record.keepUntil())
                .as("an unchanged keep period recomputes the record's keep-until")
                .isEqualTo(TeamWorkRetentionService.keepUntil(Objects.requireNonNull(record.courseEndsOn()), current));
        assertThat(record.keepUntil())
                .as("a changed keep period does not")
                .isNotEqualTo(TeamWorkRetentionService.keepUntil(
                        Objects.requireNonNull(record.courseEndsOn()), current.plusMonths(6)));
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

    /** Today's procedure, which this runbook replaces: only the workspace's last record. */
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
     * The team work as the backup holds it: no course end, and the version with its first end. A version's end only
     * moves earlier, also in a test, so the restored version is a row of its own with the backup's end.
     */
    private UUID restoreBackup() {
        jdbc.update("DELETE FROM team_work_retention WHERE workspace_id = ?", id(course));
        return version(course, item(course, team), student, backupEnd);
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
