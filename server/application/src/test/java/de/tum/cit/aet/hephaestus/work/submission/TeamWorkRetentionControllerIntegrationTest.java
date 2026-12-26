package de.tum.cit.aet.hephaestus.work.submission;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.testconfig.AuditedRequestCheck;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.submission.dto.TeamWorkRetentionDTO;
import de.tum.cit.aet.hephaestus.work.submission.dto.TeamWorkShorteningDTO;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceLifecycleService;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.Period;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * A workspace admin sets, moves and clears the default project end, which ends the time the workspace's team work is
 * kept. A stored end only ever moves earlier, and a change that ends work earlier than planned needs a confirmation.
 */
class TeamWorkRetentionControllerIntegrationTest extends AbstractWorkspaceIntegrationTest {

    private static final String ROUTE = "/workspaces/{slug}/admin/team-work/retention";

    @Autowired
    private WebTestClient client;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private WorkspaceLifecycleService lifecycle;

    @Autowired
    private TeamItemVersionRepository versions;

    private Workspace course;
    private long admin;
    private long student;
    private long board;

    @BeforeEach
    void setUp() {
        course = course("course");
        admin = member(course, "Ada Admin", WorkspaceRole.ADMIN);
        student = member(course, "Sam Student", WorkspaceRole.MEMBER);
        board = item(course, team(course, student));
    }

    /** R1 and the confirmation: nothing changes without it, and with it every later end moves to the keep-until. */
    @Test
    void shouldAskBeforeShorteningStoredEndsAndApplyTheDefaultProjectEndOnceConfirmed() {
        UUID version = version(course, board, 1, student, "300 days");
        Instant before = expiresAt(version);
        LocalDate defaultProjectEnd = today().plusDays(10);
        Instant keepUntil = keepUntil(defaultProjectEnd);

        put(course, token(admin), defaultProjectEnd, null)
                .expectStatus()
                .isEqualTo(409)
                .expectBody()
                .jsonPath("$.type")
                .value((String type) -> assertThat(type).endsWith("#retention-shortens"))
                .jsonPath("$.versionsShortened")
                .isEqualTo(1)
                .jsonPath("$.versionsEndedNow")
                .isEqualTo(0);
        assertThat(expiresAt(version)).isEqualTo(before);
        assertThat(stored(course)).isNull();
        assertThat(audit(course)).isEmpty();

        var set = Objects.requireNonNull(confirmed(defaultProjectEnd, 1)
                .expectStatus()
                .isOk()
                .expectBody(TeamWorkRetentionDTO.class)
                .returnResult()
                .getResponseBody());

        assertThat(set.defaultProjectEndsOn()).isEqualTo(defaultProjectEnd);
        assertThat(set.keepUntil()).isEqualTo(keepUntil);
        assertThat(set.keepAfterProjectEnd()).isEqualTo("P6M");
        assertThat(expiresAt(version)).isEqualTo(keepUntil);
        assertThat(stored(course)).isEqualTo(defaultProjectEnd);
        assertThat(audit(course))
                .singleElement()
                .satisfies(row -> assertThat(row)
                        .containsEntry("action", "CREATED")
                        .containsEntry("new_value", "{\"defaultProjectEndsOn\":\"" + defaultProjectEnd + "\"}"));
    }

    /** R4: an earlier default project end moves stored ends earlier again. */
    @Test
    void shouldMoveStoredEndsEarlierWhenTheDefaultProjectEndMovesEarlier() {
        UUID version = version(course, board, 1, student, "300 days");
        LocalDate later = today().plusDays(30);
        LocalDate earlier = today().plusDays(5);
        confirmed(later, 1).expectStatus().isOk().expectBody(Void.class);

        confirmed(earlier, 1).expectStatus().isOk().expectBody(Void.class);

        assertThat(expiresAt(version)).isEqualTo(keepUntil(earlier));
        assertThat(audit(course)).extracting(row -> row.get("action")).containsExactly("CREATED", "UPDATED");
    }

    /**
     * R5: a later default project end never extends a stored end; it applies to later submissions, and GET shows both.
     */
    @Test
    void shouldKeepStoredEndsWhenTheDefaultProjectEndMovesLater() {
        UUID version = version(course, board, 1, student, "300 days");
        LocalDate earlier = today().plusDays(5);
        LocalDate later = today().plusDays(30);
        confirmed(earlier, 1).expectStatus().isOk().expectBody(Void.class);

        put(course, token(admin), later, null).expectStatus().isOk().expectBody(Void.class);

        assertThat(expiresAt(version)).isEqualTo(keepUntil(earlier));
        var read = read(course, token(admin));
        assertThat(read.defaultProjectEndsOn()).isEqualTo(later);
        assertThat(read.keepUntil()).isEqualTo(keepUntil(later));
        assertThat(read.earliestStoredEnd()).isEqualTo(keepUntil(earlier));
    }

    /** R6: clearing keeps the stored ends, and clearing again records nothing. */
    @Test
    void shouldClearTheDefaultProjectEndKeepStoredEndsAndAnswerARepeatWithoutARecord() {
        UUID version = version(course, board, 1, student, "300 days");
        LocalDate defaultProjectEnd = today().plusDays(5);
        confirmed(defaultProjectEnd, 1).expectStatus().isOk().expectBody(Void.class);

        delete(course, token(admin)).expectStatus().isNoContent().expectBody(Void.class);
        delete(course, token(admin)).expectStatus().isNoContent().expectBody(Void.class);
        AuditedRequestCheck.acceptUnchanged(TeamWorkRetentionController.class, "clear");

        assertThat(stored(course)).isNull();
        assertThat(expiresAt(version)).isEqualTo(keepUntil(defaultProjectEnd));
        assertThat(audit(course)).extracting(row -> row.get("action")).containsExactly("CREATED", "DELETED");
    }

    /** The same default project end again records nothing. */
    @Test
    void shouldRecordNothingForTheSameDefaultProjectEndAgain() {
        LocalDate defaultProjectEnd = today().plusDays(5);
        put(course, token(admin), defaultProjectEnd, null).expectStatus().isOk().expectBody(Void.class);

        put(course, token(admin), defaultProjectEnd, null).expectStatus().isOk().expectBody(Void.class);
        AuditedRequestCheck.acceptUnchanged(TeamWorkRetentionController.class, "set");

        assertThat(audit(course)).hasSize(1);
    }

    /** R7: a keep-until that has passed ends the work at once; the sweep then marks it expired. */
    @Test
    void shouldEndWorkAtOnceWhenTheKeepUntilHasPassedAndLetTheSweepExpireIt() {
        UUID version = version(course, board, 1, student, "300 days");
        LocalDate longAgo = today().minusYears(2);

        put(course, token(admin), longAgo, null)
                .expectStatus()
                .isEqualTo(409)
                .expectBody()
                .jsonPath("$.versionsEndedNow")
                .isEqualTo(1);
        put(course, token(admin), longAgo, new TeamWorkShorteningDTO(1L, 1L, keepUntil(longAgo)))
                .expectStatus()
                .isOk()
                .expectBody(Void.class);

        assertThat(expiresAt(version)).isEqualTo(keepUntil(longAgo)).isBefore(Instant.now());
        assertThat(read(course, token(admin)).earliestStoredEnd()).isNull();
        transactions.executeWithoutResult(status -> versions.expireDue(20));
        assertThat(state(version)).isEqualTo("EXPIRED");
    }

    /** R9: an ended version and the work of another workspace stay as they are. */
    @Test
    void shouldLeaveEndedVersionsAndOtherWorkspacesAlone() {
        UUID withdrawn = version(course, board, 1, student, "300 days");
        jdbc.update("UPDATE team_item_version SET state = 'WITHDRAWN' WHERE id = ?", withdrawn);
        Instant withdrawnEnd = expiresAt(withdrawn);
        Workspace other = course("other");
        long neighbour = member(other, "Nia Neighbour", WorkspaceRole.MEMBER);
        UUID elsewhere = version(other, item(other, team(other, neighbour)), 1, neighbour, "300 days");
        Instant elsewhereEnd = expiresAt(elsewhere);

        put(course, token(admin), today().plusDays(5), null)
                .expectStatus()
                .isOk()
                .expectBody(Void.class);

        assertThat(expiresAt(withdrawn)).isEqualTo(withdrawnEnd);
        assertThat(expiresAt(elsewhere)).isEqualTo(elsewhereEnd);
        assertThat(stored(other)).isNull();
    }

    /** R10: only a workspace admin acts, only in a team workspace with team mentoring on. */
    @Test
    void shouldRefuseAMemberHideTheRoutesFromAnOutsiderAndAnswerNotFoundWhileTeamMentoringIsOff() {
        long outsider = id(persistAccount("Olga Outsider"));
        LocalDate defaultProjectEnd = today().plusDays(5);

        read(course, token(student), 403);
        put(course, token(student), defaultProjectEnd, null)
                .expectStatus()
                .isForbidden()
                .expectBody(Void.class);
        delete(course, token(student)).expectStatus().isForbidden().expectBody(Void.class);
        read(course, token(outsider), 404);
        put(course, token(outsider), defaultProjectEnd, null)
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
        delete(course, token(outsider)).expectStatus().isNotFound().expectBody(Void.class);

        jdbc.update("UPDATE workspace SET team_mentor_enabled = false WHERE id = ?", id(course));
        read(course, token(admin), 404);
        put(course, token(admin), defaultProjectEnd, null)
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
        delete(course, token(admin)).expectStatus().isNotFound().expectBody(Void.class);

        assertThat(stored(course)).isNull();
        assertThat(audit(course)).isEmpty();
    }

    /** A date outside 2000 to 2100 is a typing mistake: 400, and nothing is stored or recorded. */
    @Test
    void shouldRefuseADefaultProjectEndOutsideTheSupportedRange() {
        for (LocalDate date : List.of(LocalDate.of(1999, 12, 31), LocalDate.of(2101, 1, 1))) {
            put(course, token(admin), date, null).expectStatus().isBadRequest().expectBody(Void.class);
        }

        assertThat(stored(course)).isNull();
        assertThat(audit(course)).isEmpty();
    }

    /** R12: without a default project end, GET shows the instance's keep period and nothing else. */
    @Test
    void shouldReadNoDefaultProjectEndWhileNoneIsSet() {
        var read = read(course, token(admin));

        assertThat(read.defaultProjectEndsOn()).isNull();
        assertThat(read.keepUntil()).isNull();
        assertThat(read.keepAfterProjectEnd()).isEqualTo("P6M");
        assertThat(read.earliestStoredEnd()).isNull();
    }

    /** R14: a workspace purge deletes the default project end. */
    @Test
    void shouldDeleteTheDefaultProjectEndWithAPurgedWorkspace() {
        put(course, token(admin), today().plusDays(5), null)
                .expectStatus()
                .isOk()
                .expectBody(Void.class);

        lifecycle.purgeWorkspace(course.getWorkspaceSlug());

        assertThat(stored(course)).isNull();
    }

    /** A version held past the database's lock bound: the change answers 409 and changes nothing. */
    @Test
    void shouldAnswerALockThatStaysHeldWithTheCodedConflictAndChangeNothing() throws Exception {
        UUID version = version(course, board, 1, student, "300 days");
        Instant before = expiresAt(version);
        var holder = HeldTransaction.holdIn(
                transactions,
                jdbc,
                () -> jdbc.queryForList("SELECT id FROM team_item_version WHERE id = ? FOR UPDATE", version));

        var refused = CompletableFuture.runAsync(() -> confirmed(today().plusDays(5), 1)
                .expectStatus()
                .isEqualTo(409)
                .expectBody()
                .jsonPath("$.type")
                .value((String type) -> assertThat(type).endsWith("#concurrent-modification")));
        holder.commitAfter(
                refused, () -> refused.orTimeout(25, TimeUnit.SECONDS).join());

        assertThat(expiresAt(version)).isEqualTo(before);
        assertThat(stored(course)).isNull();
    }

    /** The admin's request with the confirmation of a later end that now shortens this many versions, none at once. */
    private WebTestClient.ResponseSpec confirmed(LocalDate defaultProjectEndsOn, long versionsShortened) {
        var confirm = new TeamWorkShorteningDTO(versionsShortened, 0L, keepUntil(defaultProjectEndsOn));
        return put(course, token(admin), defaultProjectEndsOn, confirm);
    }

    private WebTestClient.ResponseSpec put(
            Workspace workspace,
            String token,
            LocalDate defaultProjectEndsOn,
            @Nullable TeamWorkShorteningDTO confirm) {
        Map<String, Object> body = new HashMap<>();
        body.put("defaultProjectEndsOn", defaultProjectEndsOn.toString());
        if (confirm != null) body.put("confirm", confirm);
        return client.put()
                .uri(ROUTE, workspace.getWorkspaceSlug())
                .headers(headers -> headers.setBearerAuth(token))
                .bodyValue(body)
                .exchange();
    }

    private WebTestClient.ResponseSpec delete(Workspace workspace, String token) {
        return client.delete()
                .uri(ROUTE, workspace.getWorkspaceSlug())
                .headers(headers -> headers.setBearerAuth(token))
                .exchange();
    }

    private TeamWorkRetentionDTO read(Workspace workspace, String token) {
        return Objects.requireNonNull(client.get()
                .uri(ROUTE, workspace.getWorkspaceSlug())
                .headers(headers -> headers.setBearerAuth(token))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(TeamWorkRetentionDTO.class)
                .returnResult()
                .getResponseBody());
    }

    private void read(Workspace workspace, String token, int status) {
        client.get()
                .uri(ROUTE, workspace.getWorkspaceSlug())
                .headers(headers -> headers.setBearerAuth(token))
                .exchange()
                .expectStatus()
                .isEqualTo(status)
                .expectBody(Void.class);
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

    private UUID version(Workspace workspace, long item, int sequence, long submitter, String expiresIn) {
        UUID version = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO team_item_version(id, workspace_id, item_id, sequence_number, submitted_by, submitted_at,"
                        + " request_key, state, expires_at) VALUES (?, ?, ?, ?, ?, now(), gen_random_uuid(),"
                        + " 'AVAILABLE', date_trunc('second', clock_timestamp()) + CAST(? AS interval))",
                version,
                id(workspace),
                item,
                sequence,
                submitter,
                expiresIn);
        return version;
    }

    private Instant expiresAt(UUID version) {
        return Objects.requireNonNull(jdbc.queryForObject(
                        "SELECT expires_at FROM team_item_version WHERE id = ?", Timestamp.class, version))
                .toInstant();
    }

    private String state(UUID version) {
        return Objects.requireNonNull(
                jdbc.queryForObject("SELECT state FROM team_item_version WHERE id = ?", String.class, version));
    }

    private @Nullable LocalDate stored(Workspace workspace) {
        List<LocalDate> dates = jdbc.query(
                "SELECT default_project_ends_on FROM team_work_retention WHERE workspace_id = ?",
                (rs, row) -> rs.getObject(1, LocalDate.class),
                id(workspace));
        return dates.isEmpty() ? null : dates.getFirst();
    }

    /** The workspace's default project end audit rows, oldest first. */
    private List<Map<String, @Nullable Object>> audit(Workspace workspace) {
        return jdbc.queryForList(
                "SELECT action, old_value, new_value FROM config_audit_event"
                        + " WHERE entity_type = 'TEAM_WORK_RETENTION' AND entity_id = ? ORDER BY occurred_at, id",
                Long.toString(id(workspace)));
    }

    private static Instant keepUntil(LocalDate defaultProjectEndsOn) {
        return TeamWorkRetentionService.keepUntil(defaultProjectEndsOn, Period.ofMonths(6));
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
