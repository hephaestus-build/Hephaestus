package de.tum.cit.aet.hephaestus.work.submission;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.testconfig.AccountFixtures;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.TestAuthUtils;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.TeamSubmissions;
import de.tum.cit.aet.hephaestus.work.spi.TeamSubmissions.CaptureRoute;
import de.tum.cit.aet.hephaestus.work.spi.TeamSubmissions.Draft;
import de.tum.cit.aet.hephaestus.work.spi.TeamSubmissions.Note;
import de.tum.cit.aet.hephaestus.work.spi.TeamSubmissions.Sender;
import de.tum.cit.aet.hephaestus.work.spi.TeamSubmissions.Submitted;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.MembershipService;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.project.TeamProjectService;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;

/** Who may withdraw a submitted version, and what a withdrawal leaves behind. */
class TeamVersionWithdrawalIntegrationTest extends BaseIntegrationTest {

    private static final ItemKind BOARD = new ItemKind("team.board");

    @Autowired
    private WebTestClient client;

    @Autowired
    private TeamSubmissions submissions;

    @Autowired
    private TeamVersionWithdrawals withdrawals;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private MembershipService memberships;

    @Autowired
    private TeamProjectService teamProjects;

    private Workspace course;
    private Workspace otherCourse;
    private long student;
    private long classmate;
    private UUID team;
    private Submitted version;
    private Submitted kept;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        course = workspace("course");
        otherCourse = workspace("other-course");
        student = member(course, WorkspaceRole.MEMBER);
        classmate = member(course, WorkspaceRole.MEMBER);
        team = team(course, student, classmate);
        version = submit(null, "figma-v1.json");
        kept = submit(version.itemId(), "figma-v2.json");
    }

    @Test
    void shouldDeleteTheContentAndRecordTheWithdrawalWhenAMemberWithdrawsAVersion() {
        withdraw(student, team, version.versionId())
                .expectStatus()
                .isNoContent()
                .expectBody(Void.class);

        assertThat(state(version.versionId())).isEqualTo("WITHDRAWN");
        assertThat(count("SELECT count(*) FROM team_item_version WHERE id = ? AND title IS NULL", version.versionId()))
                .isOne();
        for (String content : new String[] {"team_snapshot", "team_context"}) {
            assertThat(count("SELECT count(*) FROM " + content + " WHERE version_id = ?", version.versionId()))
                    .as(content)
                    .isZero();
        }
        assertThat(state(kept.versionId())).isEqualTo("AVAILABLE");
        assertThat(count("SELECT count(*) FROM team_snapshot WHERE version_id = ?", kept.versionId()))
                .isOne();
        assertThat(recorded(version.versionId())).isOne();
        assertThat(recorded(kept.versionId())).isZero();
    }

    @Test
    void shouldAnswerARepeatedWithdrawalWithoutRecordingItAgain() {
        withdraw(student, team, version.versionId())
                .expectStatus()
                .isNoContent()
                .expectBody(Void.class);

        withdraw(student, team, version.versionId())
                .expectStatus()
                .isNoContent()
                .expectBody(Void.class);

        assertThat(recorded(version.versionId())).isOne();
    }

    @Test
    void shouldLetAnotherCurrentMemberOfTheTeamWithdrawAVersion() {
        withdraw(classmate, team, version.versionId())
                .expectStatus()
                .isNoContent()
                .expectBody(Void.class);

        assertThat(state(version.versionId())).isEqualTo("WITHDRAWN");
        assertThat(state(kept.versionId())).isEqualTo("AVAILABLE");
        assertThat(recorded(version.versionId())).isOne();
    }

    /** The team's work stays the team's to take back while team mentoring is off; turning it on changes nothing. */
    @Test
    void shouldLetACurrentMemberWithdrawAVersionWhileTeamMentoringIsOffAndRefuseEveryoneElseTheSame() {
        jdbc.update("UPDATE workspace SET team_mentor_enabled = false WHERE id = ?", id(course));
        var unknown = notFound(withdraw(student, team, UUID.randomUUID()));
        long outsider = member(course, WorkspaceRole.MEMBER);

        assertThat(notFound(withdraw(outsider, team, version.versionId()))).isEqualTo(unknown);
        assertThat(state(version.versionId())).isEqualTo("AVAILABLE");

        withdraw(classmate, team, version.versionId())
                .expectStatus()
                .isNoContent()
                .expectBody(Void.class);

        assertThat(state(version.versionId())).isEqualTo("WITHDRAWN");
        assertThat(count("SELECT count(*) FROM team_snapshot WHERE version_id = ?", version.versionId()))
                .isZero();
        assertThat(state(kept.versionId())).isEqualTo("AVAILABLE");
        assertThat(recorded(version.versionId())).isOne();

        jdbc.update("UPDATE workspace SET team_mentor_enabled = true WHERE id = ?", id(course));

        assertThat(state(version.versionId())).isEqualTo("WITHDRAWN");
        assertThat(state(kept.versionId())).isEqualTo("AVAILABLE");
    }

    /**
     * The setting no longer decides a withdrawal, so the other gates must still refuse while team mentoring is off: a
     * blocked account at the write fence, and a suspended workspace at its lock. The service is called directly, past
     * the filters that answer first over HTTP.
     */
    @ParameterizedTest
    @ValueSource(strings = {"blocked account", "suspended workspace"})
    void shouldStillRefuseAndChangeNothingWhileTeamMentoringIsOff(String refusal) {
        jdbc.update("UPDATE workspace SET team_mentor_enabled = false WHERE id = ?", id(course));
        switch (refusal) {
            case "blocked account" -> jdbc.update("UPDATE account SET status = 'BLOCKED' WHERE id = ?", classmate);
            case "suspended workspace" ->
                jdbc.update("UPDATE workspace SET status = 'SUSPENDED' WHERE id = ?", id(course));
            default -> throw new IllegalArgumentException(refusal);
        }

        assertThatThrownBy(() -> withdrawals.withdraw(id(course), team, version.versionId(), classmate))
                .isInstanceOf(EntityNotFoundException.class);

        assertUnchanged();
        assertThat(recorded(version.versionId())).isZero();
    }

    /** Each of these reads the same, so a guessed id tells nothing. */
    @ParameterizedTest
    @ValueSource(
            strings = {
                "member outside the team",
                "workspace admin outside the team",
                "member of another team",
                "blocked account",
                "removed team",
                "unknown version",
                "version of another team",
                "team of another workspace",
                "another workspace",
            })
    void shouldAnswerAsForAnUnknownVersionAndChangeNothingWhenTheCallerMayNotWithdrawIt(String refusal) {
        var unknown = notFound(withdraw(student, team, UUID.randomUUID()));
        long caller = student;
        UUID path = team;
        UUID target = version.versionId();
        Workspace workspace = course;
        switch (refusal) {
            case "member outside the team" -> caller = member(course, WorkspaceRole.MEMBER);
            case "workspace admin outside the team" -> caller = member(course, WorkspaceRole.ADMIN);
            case "member of another team" -> {
                caller = member(course, WorkspaceRole.MEMBER);
                path = team(course, caller);
            }
            case "blocked account" -> jdbc.update("UPDATE account SET status = 'BLOCKED' WHERE id = ?", student);
            case "removed team" ->
                jdbc.update(
                        "UPDATE project_team SET removed_at = now() WHERE workspace_id = ? AND id = ?",
                        id(course),
                        team);
            case "unknown version" -> target = UUID.randomUUID();
            case "version of another team" -> path = team(course, student);
            case "team of another workspace" -> {
                memberships.createMembership(otherCourse, student, WorkspaceRole.MEMBER);
                path = team(otherCourse, student);
            }
            case "another workspace" -> {
                memberships.createMembership(otherCourse, student, WorkspaceRole.MEMBER);
                workspace = otherCourse;
            }
            default -> throw new IllegalArgumentException(refusal);
        }

        assertThat(notFound(withdraw(workspace, caller, path, target))).isEqualTo(unknown);

        // A removed team withdraws its versions itself; every other refusal leaves the version as it was.
        if (!refusal.equals("removed team")) assertUnchanged();
        assertThat(recorded(version.versionId())).isZero();
    }

    /** A former member reads as a member outside the team. The leaver did not submit, so the leave ends nothing. */
    @Test
    void shouldAnswerAFormerMemberOfTheTeamAsForAnUnknownVersionAndChangeNothing() {
        teamProjects.leave(id(course), team, classmate);

        assertThat(notFound(withdraw(classmate, team, version.versionId())))
                .isEqualTo(notFound(withdraw(student, team, UUID.randomUUID())));
        assertUnchanged();
    }

    @Test
    void shouldRefuseACallerWithoutAnAccount() {
        String csrf = TestAuthUtils.fetchCsrfToken(client);
        client.delete()
                .uri(
                        "/workspaces/{slug}/team-projects/{team}/versions/{version}",
                        course.getWorkspaceSlug(),
                        team,
                        version.versionId())
                .headers(TestAuthUtils.withCsrf(csrf))
                .exchange()
                .expectStatus()
                .isUnauthorized()
                .expectBody(Void.class);

        assertUnchanged();
    }

    @Test
    void shouldAnswerAndKeepHowAVersionEndedWhenItHadAlreadyEnded() {
        jdbc.update(
                "UPDATE team_item_version SET state = 'EXPIRED', title = NULL WHERE workspace_id = ? AND id = ?",
                id(course),
                version.versionId());

        withdraw(student, team, version.versionId())
                .expectStatus()
                .isNoContent()
                .expectBody(Void.class);

        assertThat(state(version.versionId())).isEqualTo("EXPIRED");
        assertThat(recorded(version.versionId())).isZero();
    }

    /** The workspace filter answers first, with the 404 of a workspace that is not there. */
    @Test
    void shouldAnswerNotFoundAndChangeNothingWhenTheWorkspaceIsNotActive() {
        jdbc.update("UPDATE workspace SET status = 'SUSPENDED' WHERE id = ?", id(course));

        notFound(withdraw(student, team, version.versionId()));

        assertUnchanged();
    }

    /** A suspension that commits after the filter has admitted the request must still stop the withdrawal. */
    @Test
    void shouldAnswerAsForAnUnknownVersionAndChangeNothingWhenTheWorkspaceIsSuspendedBeforeTheWithdrawalLocksIt() {
        jdbc.update("UPDATE workspace SET status = 'SUSPENDED' WHERE id = ?", id(course));

        assertThatThrownBy(() -> withdrawals.withdraw(id(course), team, version.versionId(), student))
                .isInstanceOf(EntityNotFoundException.class);

        assertUnchanged();
    }

    /** An unclaimed account is a member on record, but no one has proven that it is theirs: it writes nothing. */
    @Test
    void shouldAnswerAsForAnUnknownVersionAndChangeNothingWhenTheCallerIsAnUnclaimedAccount() {
        long unclaimed =
                Objects.requireNonNull(accounts.save(AccountFixtures.withStatus("Guest", Account.Status.UNCLAIMED))
                        .getId());
        memberships.createMembership(course, unclaimed, WorkspaceRole.MEMBER);
        addToTeam(course, team, unclaimed);

        assertThatThrownBy(() -> withdrawals.withdraw(id(course), team, version.versionId(), unclaimed))
                .isInstanceOf(EntityNotFoundException.class);

        assertUnchanged();
    }

    /** Two members withdraw one version at once: both are answered, and the journal records one withdrawal. */
    @Test
    void shouldRecordOneWithdrawalWhenTwoMembersWithdrawTheSameVersionAtOnce() throws Exception {
        var holding = HeldTransaction.holdIn(
                transactions, jdbc, () -> withdrawals.withdraw(id(course), team, version.versionId(), student));

        var second = CompletableFuture.runAsync(() -> withdraw(classmate, team, version.versionId())
                .expectStatus()
                .isNoContent()
                .expectBody(Void.class));
        holding.commitAfter(second);
        second.get(20, TimeUnit.SECONDS);

        assertThat(state(version.versionId())).isEqualTo("WITHDRAWN");
        assertThat(recorded(version.versionId())).isOne();
        assertThat(state(kept.versionId())).isEqualTo("AVAILABLE");
    }

    /**
     * An insert that refers to a version takes {@code FOR KEY SHARE} on it through its foreign key. The content tables
     * refuse an insert for an existing version before that check, so the test takes the same lock directly.
     */
    @Test
    void shouldNotMakeAWriteThatReferencesTheVersionWaitWhileAWithdrawalHoldsIt() throws Exception {
        var holding = HeldTransaction.holdIn(
                transactions, jdbc, () -> withdrawals.withdraw(id(course), team, version.versionId(), student));

        try {
            var referenced = transactions.execute(status -> {
                jdbc.execute("SET LOCAL lock_timeout = '2s'");
                return jdbc.queryForList(
                        "SELECT id FROM team_item_version WHERE workspace_id = ? AND id = ? FOR KEY SHARE",
                        UUID.class,
                        id(course),
                        version.versionId());
            });
            assertThat(referenced).containsExactly(version.versionId());
        } finally {
            holding.commitAfter(CompletableFuture.completedFuture(null));
        }
    }

    @Test
    void shouldAnswerBusyAndChangeNothingWhenAnotherWriterHoldsTheVersionTooLong() throws Exception {
        var holding = HeldTransaction.holdIn(
                transactions,
                jdbc,
                () -> jdbc.query(
                        "SELECT id FROM team_item_version WHERE workspace_id = ? AND id = ? FOR UPDATE",
                        rs -> {},
                        id(course),
                        version.versionId()));

        var withdrawing = CompletableFuture.runAsync(() -> withdraw(student, team, version.versionId())
                .expectStatus()
                .isEqualTo(HttpStatus.CONFLICT)
                .expectBody(Void.class));

        try {
            withdrawing.get(18, TimeUnit.SECONDS);
        } finally {
            holding.commitAfter(withdrawing);
        }
        assertUnchanged();
    }

    /** A submission of the same document as a version that is being withdrawn must not return that version. */
    @Test
    void shouldStoreANewVersionWhenTheSameDocumentIsSubmittedWhileItsVersionIsWithdrawn() throws Exception {
        var holding = HeldTransaction.holdIn(
                transactions, jdbc, () -> withdrawals.withdraw(id(course), team, kept.versionId(), student));

        var submitting = CompletableFuture.supplyAsync(() -> submit(version.itemId(), "figma-v2.json"));
        holding.commitAfter(submitting);

        var submitted = submitting.get(20, TimeUnit.SECONDS);
        assertThat(submitted.created()).isTrue();
        assertThat(submitted.sequence()).isEqualTo(3);
        assertThat(state(kept.versionId())).isEqualTo("WITHDRAWN");
    }

    private WebTestClient.ResponseSpec withdraw(long account, UUID teamId, UUID versionId) {
        return withdraw(course, account, teamId, versionId);
    }

    private WebTestClient.ResponseSpec withdraw(Workspace workspace, long account, UUID teamId, UUID versionId) {
        return client.delete()
                .uri(
                        "/workspaces/{slug}/team-projects/{team}/versions/{version}",
                        workspace.getWorkspaceSlug(),
                        teamId,
                        versionId)
                .headers(headers -> headers.setBearerAuth("mock-jwt-member-" + account))
                .exchange();
    }

    /** The 404 body, which must not differ between an unknown id and one that the caller may not withdraw. */
    private static String notFound(WebTestClient.ResponseSpec response) {
        return Objects.requireNonNull(response.expectStatus()
                        .isNotFound()
                        .expectBody(String.class)
                        .returnResult()
                        .getResponseBody())
                .replaceAll("\"(instance|requestId)\":\"[^\"]*\"", "");
    }

    private void assertUnchanged() {
        assertThat(state(version.versionId())).isEqualTo("AVAILABLE");
        assertThat(count("SELECT count(*) FROM team_snapshot WHERE version_id = ?", version.versionId()))
                .isOne();
        assertThat(recorded(version.versionId())).isZero();
    }

    private Submitted submit(@Nullable Long item, String fixture) {
        try {
            var document = new ClassPathResource("team-review/" + fixture).getContentAsByteArray();
            return submissions.submit(
                    new Sender(id(course), team, student),
                    CaptureRoute.PLUGIN_CAPTURE,
                    new Draft(
                            item,
                            BOARD,
                            "figma-selection/1",
                            document,
                            "Cup return",
                            new Note("Why", true),
                            null,
                            null),
                    UUID.randomUUID());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private Workspace workspace(String name) {
        var workspace = workspaces.save(WorkspaceTestFixtures.activeWorkspace(
                name + "-" + UUID.randomUUID().toString().substring(0, 8)));
        jdbc.update("UPDATE workspace SET team_mentor_enabled = true WHERE id = ?", workspace.getId());
        return workspace;
    }

    private long member(Workspace workspace, WorkspaceRole role) {
        long account =
                Objects.requireNonNull(accounts.save(AccountFixtures.withStatus("Student", Account.Status.ACTIVE))
                        .getId());
        memberships.createMembership(workspace, account, role);
        return account;
    }

    private UUID team(Workspace workspace, long... accountIds) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO project_team(id, workspace_id, name, created_at) VALUES (?, ?, 'Cups', now())",
                id,
                id(workspace));
        for (long account : accountIds) addToTeam(workspace, id, account);
        return id;
    }

    private void addToTeam(Workspace workspace, UUID teamId, long account) {
        jdbc.update(
                "INSERT INTO project_team_member(id, workspace_id, team_id, account_id, joined_at)"
                        + " VALUES (gen_random_uuid(), ?, ?, ?, now())",
                id(workspace),
                teamId,
                account);
    }

    private static long id(Workspace workspace) {
        return Objects.requireNonNull(workspace.getId());
    }

    private String state(UUID versionId) {
        return Objects.requireNonNull(
                jdbc.queryForObject("SELECT state FROM team_item_version WHERE id = ?", String.class, versionId));
    }

    private long recorded(UUID versionId) {
        return count(
                "SELECT count(*) FROM privacy_journal WHERE kind = 'TEAM_VERSION_WITHDRAWN' AND refs ->> 'versionId' = ?",
                versionId.toString());
    }

    private long count(String sql, Object... arguments) {
        return Objects.requireNonNull(jdbc.queryForObject(sql, Long.class, arguments));
    }
}
