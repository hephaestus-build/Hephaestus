package de.tum.cit.aet.hephaestus.work.submission;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.AuditedRequestCheck;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.SubmittedVersions;
import de.tum.cit.aet.hephaestus.work.spi.TeamSubmissionRefusedException;
import de.tum.cit.aet.hephaestus.work.spi.TeamSubmissionRefusedException.Reason;
import de.tum.cit.aet.hephaestus.work.spi.TeamSubmissions;
import de.tum.cit.aet.hephaestus.work.spi.TeamSubmissions.CaptureRoute;
import de.tum.cit.aet.hephaestus.work.spi.TeamSubmissions.Draft;
import de.tum.cit.aet.hephaestus.work.spi.TeamSubmissions.Sender;
import de.tum.cit.aet.hephaestus.work.spi.TeamSubmissions.Submitted;
import de.tum.cit.aet.hephaestus.work.submission.dto.TeamProjectWorkEndDTO;
import de.tum.cit.aet.hephaestus.work.submission.dto.TeamWorkShorteningDTO;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceLifecycleService;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.sql.Timestamp;
import java.time.Duration;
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
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * A workspace admin sets, moves and clears the end of one team project's work. The workspace end stays the ceiling and
 * the default: a version ends at the earlier of the two keep-untils. A project end changes no sibling project, and no
 * stored end ever moves later.
 *
 * <p>Two team projects of one workspace: V (member {@code p1}) and T (member {@code p3}).
 */
class TeamProjectWorkEndIntegrationTest extends AbstractWorkspaceIntegrationTest {

    private static final String ROUTE = "/workspaces/{slug}/admin/team-projects/{teamProjectId}/work-end";
    private static final String WORKSPACE_ROUTE = "/workspaces/{slug}/admin/team-work/retention";
    private static final ItemKind BOARD = new ItemKind("team.board");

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

    @Autowired
    private TeamSubmissions submissions;

    @Autowired
    private SubmittedVersions submitted;

    @Autowired
    private TeamProjectWorkEndService workEnds;

    @Autowired
    private ObjectMapper mapper;

    private Workspace teamWorkspace;
    private long admin;
    private long p1;
    private long p3;
    private UUID v;
    private UUID t;

    @BeforeEach
    void setUp() {
        teamWorkspace = teamWorkspace("team-workspace");
        admin = member(teamWorkspace, "Ada Admin", WorkspaceRole.ADMIN);
        p1 = member(teamWorkspace, "Pia One", WorkspaceRole.MEMBER);
        p3 = member(teamWorkspace, "Paul Three", WorkspaceRole.MEMBER);
        v = team(teamWorkspace, p1);
        t = team(teamWorkspace, p3);
    }

    /**
     * T's keep-until has passed: T keeps no new work, and V submits and reads its content as before, with its usual
     * end. A project closes at its keep-until, not on the day after its end: U ended yesterday and still takes work.
     */
    @Test
    void shouldLetProjectVSubmitAndReadWhenProjectTHasEnded() {
        Submitted ofT = submit(teamWorkspace, t, p3, "figma-v1.json");
        put(teamWorkspace, t, today().minusYears(2), endingNow(today().minusYears(2)))
                .expectStatus()
                .isOk()
                .expectBody(Void.class);
        UUID u = team(teamWorkspace, p1);
        put(teamWorkspace, u, today().minusDays(1), null).expectStatus().isOk().expectBody(Void.class);

        assertRefused(() -> submit(teamWorkspace, t, p3, "figma-v2.json"), Reason.RETENTION_ENDED);
        Submitted ofV = submit(teamWorkspace, v, p1, "figma-v1.json");
        Submitted ofU = submit(teamWorkspace, u, p1, "figma-v1.json");

        assertThat(Duration.between(ofV.submittedAt(), ofV.expiresAt())).isEqualTo(Duration.ofDays(365));
        var ref = new SubmittedVersions.Ref(ofV.itemId(), ofV.versionId());
        assertThat(submitted.states(id(teamWorkspace), List.of(ref)))
                .containsEntry(ref, SubmittedVersions.State.AVAILABLE);
        assertThat(submitted.titles(id(teamWorkspace), List.of(ref))).containsEntry(ref, "Cup return");
        assertThat(snapshotContent(ofV.versionId())).isEqualTo(document("figma-v1.json"));
        assertThat(expiresAt(ofT.versionId())).isBefore(Instant.now());
        assertThat(count(
                        "SELECT count(*) FROM team_item_version v JOIN team_item i ON i.id = v.item_id"
                                + " WHERE i.workspace_id = ? AND i.team_id = ?",
                        id(teamWorkspace),
                        t))
                .as("the refused submission stored no version")
                .isOne();
        assertThat(count(
                        "SELECT count(*) FROM team_snapshot s JOIN team_item_version v ON v.id = s.version_id"
                                + " JOIN team_item i ON i.id = v.item_id WHERE i.workspace_id = ? AND i.team_id = ?",
                        id(teamWorkspace),
                        t))
                .as("the refused submission stored no snapshot")
                .isOne();
        assertThat(ofU.expiresAt()).isEqualTo(keepUntil(today().minusDays(1)));
    }

    /** Setting and clearing T's end, also with a confirmation, never touches V's versions. */
    @Test
    void shouldLeaveProjectVUnchangedWhenProjectTsEndIsSetOrCleared() {
        UUID ofV = version(teamWorkspace, item(teamWorkspace, v), p1, "300 days");
        UUID ofT = version(teamWorkspace, item(teamWorkspace, t), p3, "300 days");
        Instant vEnd = expiresAt(ofV);
        LocalDate endsOn = today().plusDays(10);

        put(teamWorkspace, t, endsOn, null)
                .expectStatus()
                .isEqualTo(409)
                .expectBody()
                .jsonPath("$.type")
                .value((String type) -> assertThat(type).endsWith("#retention-shortens"))
                .jsonPath("$.versionsShortened")
                .isEqualTo(1);
        assertThat(stored(teamWorkspace, t)).isNull();
        var set = read(put(teamWorkspace, t, endsOn, shortening(1, endsOn)));
        delete(teamWorkspace, t).expectStatus().isNoContent().expectBody(Void.class);

        assertThat(set.endsOn()).isEqualTo(endsOn);
        assertThat(set.keepUntil()).isEqualTo(keepUntil(endsOn));
        assertThat(set.keepAfterEnd()).isEqualTo("P6M");
        assertThat(expiresAt(ofT)).isEqualTo(keepUntil(endsOn));
        assertThat(expiresAt(ofV)).isEqualTo(vEnd);
        assertThat(stored(teamWorkspace, v)).isNull();
        assertThat(workspaceEnd(teamWorkspace))
                .as("a project end is not the workspace end")
                .isNull();
        assertThat(audit(t)).extracting(row -> row.get("action")).containsExactly("CREATED", "DELETED");
    }

    /**
     * The workspace end caps every project: a later project end gives the workspace's keep-until, an earlier one its
     * own, and a project without an end gets the workspace's. A new submission ends no later than the ceiling.
     */
    @Test
    void shouldCapEveryProjectEndAtTheWorkspaceEnd() {
        UUID ofT = version(teamWorkspace, item(teamWorkspace, t), p3, "300 days");
        UUID u = team(teamWorkspace, p1);
        UUID ofU = version(teamWorkspace, item(teamWorkspace, u), p1, "300 days");
        LocalDate workspaceEndsOn = today().plusDays(20);
        LocalDate later = today().plusDays(40);
        LocalDate earlier = today().plusDays(5);
        putWorkspace(teamWorkspace, admin, workspaceEndsOn, 2);

        var capped = read(put(teamWorkspace, t, later, null));
        var own = read(put(teamWorkspace, u, earlier, shortening(1, earlier)));
        var inherited = read(teamWorkspace, v);

        assertThat(capped.endsOn()).isEqualTo(later);
        assertThat(capped.keepUntil()).isEqualTo(keepUntil(workspaceEndsOn));
        assertThat(expiresAt(ofT)).isEqualTo(keepUntil(workspaceEndsOn));
        assertThat(own.keepUntil()).isEqualTo(keepUntil(earlier));
        assertThat(expiresAt(ofU)).isEqualTo(keepUntil(earlier));
        assertThat(inherited.endsOn()).isNull();
        assertThat(inherited.keepUntil()).isEqualTo(keepUntil(workspaceEndsOn));
        assertThat(submit(teamWorkspace, t, p3, "figma-v1.json").expiresAt()).isEqualTo(keepUntil(workspaceEndsOn));
        assertThat(submit(teamWorkspace, u, p1, "figma-v1.json").expiresAt()).isEqualTo(keepUntil(earlier));
    }

    /** A later end and a clear change only later submissions: the stored end stays, and the row follows the request. */
    @Test
    void shouldKeepAStoredEndWhenAnEndIsClearedOrSetLater() {
        UUID ofT = version(teamWorkspace, item(teamWorkspace, t), p3, "300 days");
        LocalDate early = today().plusDays(5);
        LocalDate later = today().plusDays(30);
        put(teamWorkspace, t, early, shortening(1, early)).expectStatus().isOk().expectBody(Void.class);

        var moved = read(put(teamWorkspace, t, later, null));
        assertThat(expiresAt(ofT)).isEqualTo(keepUntil(early));
        assertThat(stored(teamWorkspace, t)).isEqualTo(later);
        assertThat(moved.earliestStoredEnd()).isEqualTo(keepUntil(early));

        delete(teamWorkspace, t).expectStatus().isNoContent().expectBody(Void.class);
        assertThat(expiresAt(ofT)).isEqualTo(keepUntil(early));
        assertThat(stored(teamWorkspace, t)).isNull();
        assertThat(Duration.between(
                        Instant.now(),
                        submit(teamWorkspace, t, p3, "figma-v1.json").expiresAt()))
                .as("a later submission gets the 365 days again")
                .isGreaterThan(Duration.ofDays(364));
        assertThat(audit(t)).extracting(row -> row.get("action")).containsExactly("CREATED", "UPDATED", "DELETED");
    }

    /**
     * A workspace end and a project end lead to the same stored ends in either order. In workspace A the workspace end
     * comes first, in workspace B the project ends do. T's own end is earlier than the workspace's, U's is later.
     */
    @Test
    void shouldReachTheSameEndsInEitherOrderOfWorkspaceAndProjectChanges() {
        LocalDate workspaceEndsOn = today().plusDays(20);
        LocalDate earlier = today().plusDays(5);
        LocalDate later = today().plusDays(40);
        for (boolean workspaceFirst : List.of(true, false)) {
            Workspace workspace = teamWorkspace(workspaceFirst ? "workspace-first" : "projects-first");
            long owner = member(workspace, "Ada Admin", WorkspaceRole.ADMIN);
            long person = member(workspace, "Pia One", WorkspaceRole.MEMBER);
            UUID sibling = team(workspace, person);
            UUID early = team(workspace, person);
            UUID late = team(workspace, person);
            UUID ofSibling = version(workspace, item(workspace, sibling), person, "300 days");
            UUID ofEarly = version(workspace, item(workspace, early), person, "300 days");
            UUID ofLate = version(workspace, item(workspace, late), person, "300 days");

            if (workspaceFirst) putWorkspace(workspace, owner, workspaceEndsOn, 3);
            put(workspace, owner, early, earlier, shortening(1, earlier))
                    .expectStatus()
                    .isOk()
                    .expectBody(Void.class);
            put(workspace, owner, late, later, workspaceFirst ? null : shortening(1, later))
                    .expectStatus()
                    .isOk()
                    .expectBody(Void.class);
            if (!workspaceFirst) putWorkspace(workspace, owner, workspaceEndsOn, 2);

            String order = workspaceFirst ? "workspace first" : "projects first";
            assertThat(expiresAt(ofSibling)).as(order).isEqualTo(keepUntil(workspaceEndsOn));
            assertThat(expiresAt(ofEarly)).as(order).isEqualTo(keepUntil(earlier));
            assertThat(expiresAt(ofLate)).as(order).isEqualTo(keepUntil(workspaceEndsOn));
            assertThat(stored(workspace, late)).as(order).isEqualTo(later);
        }
    }

    /** The same end again changes no row and no version and writes no audit row; an empty clear does neither. */
    @Test
    void shouldChangeNothingWhenTheSameEndIsSetAgain() {
        UUID ofT = version(teamWorkspace, item(teamWorkspace, t), p3, "300 days");
        LocalDate endsOn = today().plusDays(5);
        put(teamWorkspace, t, endsOn, shortening(1, endsOn))
                .expectStatus()
                .isOk()
                .expectBody(Void.class);
        Instant end = expiresAt(ofT);
        Instant updated = updatedAt(teamWorkspace, t);

        put(teamWorkspace, t, endsOn, null).expectStatus().isOk().expectBody(Void.class);
        AuditedRequestCheck.acceptUnchanged(TeamProjectWorkEndController.class, "set");
        delete(teamWorkspace, v).expectStatus().isNoContent().expectBody(Void.class);
        AuditedRequestCheck.acceptUnchanged(TeamProjectWorkEndController.class, "clear");

        assertThat(expiresAt(ofT)).isEqualTo(end);
        assertThat(stored(teamWorkspace, t)).isEqualTo(endsOn);
        assertThat(updatedAt(teamWorkspace, t)).isEqualTo(updated);
        assertThat(audit(t)).hasSize(1);
        assertThat(audit(v)).isEmpty();
    }

    /**
     * Only a workspace admin acts. Another workspace's project, a removed project, an unknown id and a workspace with
     * team mentoring off answer the same 404 as a project that does not exist.
     */
    @Test
    void shouldRefuseAProjectEndForAMemberAndForAnotherWorkspacesProject() {
        LocalDate endsOn = today().plusDays(5);
        Workspace other = teamWorkspace("other");
        long neighbour = member(other, "Nia Neighbour", WorkspaceRole.MEMBER);
        UUID abroad = team(other, neighbour);
        UUID removed = team(teamWorkspace, p1);
        jdbc.update(
                "UPDATE project_team SET removed_at = now() WHERE id = ? AND workspace_id = ?",
                removed,
                id(teamWorkspace));

        read(teamWorkspace, t, token(p3), 403);
        put(teamWorkspace, token(p3), t, endsOn, null)
                .expectStatus()
                .isForbidden()
                .expectBody(Void.class);
        delete(teamWorkspace, token(p3), t).expectStatus().isForbidden().expectBody(Void.class);
        for (UUID missing : List.of(abroad, removed, UUID.randomUUID())) {
            read(teamWorkspace, missing, token(admin), 404);
            put(teamWorkspace, token(admin), missing, endsOn, null)
                    .expectStatus()
                    .isNotFound()
                    .expectBody(Void.class);
            delete(teamWorkspace, token(admin), missing)
                    .expectStatus()
                    .isNotFound()
                    .expectBody(Void.class);
        }
        jdbc.update("UPDATE workspace SET team_mentor_enabled = false WHERE id = ?", id(teamWorkspace));
        read(teamWorkspace, t, token(admin), 404);
        put(teamWorkspace, token(admin), t, endsOn, null)
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
        delete(teamWorkspace, token(admin), t).expectStatus().isNotFound().expectBody(Void.class);

        for (UUID team : List.of(t, abroad, removed)) {
            assertThat(count("SELECT count(*) FROM team_project_work_end WHERE team_id = ?", team))
                    .isZero();
            assertThat(audit(team)).isEmpty();
        }
    }

    /** An end in the past ends T's version at once, and the expiry job ends it and deletes its content; V's stays. */
    @Test
    void shouldExpireAndEraseAVersionAtItsEarlierEnd() {
        Submitted ofT = submit(teamWorkspace, t, p3, "figma-v1.json");
        Submitted ofV = submit(teamWorkspace, v, p1, "figma-v1.json");
        LocalDate longAgo = today().minusYears(2);

        put(teamWorkspace, t, longAgo, null)
                .expectStatus()
                .isEqualTo(409)
                .expectBody()
                .jsonPath("$.versionsEndedNow")
                .isEqualTo(1);
        put(teamWorkspace, t, longAgo, endingNow(longAgo)).expectStatus().isOk().expectBody(Void.class);
        transactions.executeWithoutResult(status -> versions.expireDue(20));

        assertThat(expiresAt(ofT.versionId())).isEqualTo(keepUntil(longAgo));
        assertThat(state(ofT.versionId())).isEqualTo("EXPIRED");
        assertThat(snapshots(ofT.versionId())).isZero();
        assertThat(state(ofV.versionId())).isEqualTo("AVAILABLE");
        assertThat(snapshots(ofV.versionId())).isOne();
        assertThat(Duration.between(ofV.submittedAt(), expiresAt(ofV.versionId())))
                .isEqualTo(Duration.ofDays(365));
    }

    /**
     * The workspace's end was set under a longer keep period, so T's stored version ends later than the workspace's
     * keep-until under today's period. Setting T's end moves that version to T's own keep-until, and the change records
     * that keep-until, so a restore reproduces it. The response's keep-until is what a submission made now gets: the
     * earlier workspace keep-until. The stored version shows in earliestStoredEnd.
     */
    @Test
    void shouldAnswerTheEndOfANewSubmissionWhenAStoredVersionEndsLaterAfterAKeepPeriodChange() {
        LocalDate workspaceEndsOn = today().plusDays(10);
        LocalDate endsOn = today().plusDays(20);
        jdbc.update(
                "INSERT INTO team_work_retention(workspace_id, default_project_ends_on, updated_at) VALUES (?, ?, now())",
                id(teamWorkspace),
                workspaceEndsOn);
        // As the workspace end left it under an earlier keep period of seven months.
        UUID ofT = versionEndingAt(
                teamWorkspace,
                item(teamWorkspace, t),
                p3,
                TeamWorkRetentionService.keepUntil(workspaceEndsOn, Period.ofMonths(7)));

        var set = read(put(teamWorkspace, t, endsOn, shortening(1, endsOn)));

        assertThat(expiresAt(ofT)).isEqualTo(keepUntil(endsOn));
        assertThat(set.endsOn()).isEqualTo(endsOn);
        assertThat(set.keepUntil()).isEqualTo(keepUntil(workspaceEndsOn));
        assertThat(set.earliestStoredEnd()).isEqualTo(keepUntil(endsOn));
        assertThat(submit(teamWorkspace, t, p3, "figma-v1.json").expiresAt()).isEqualTo(keepUntil(workspaceEndsOn));
        List<JsonNode> facts = jdbc.query(
                "SELECT refs::text FROM privacy_journal WHERE kind = 'TEAM_WORK_END_CHANGED'"
                        + " AND (refs ->> 'workspaceId')::bigint = ? ORDER BY id",
                (row, index) -> mapper.readTree(row.getString(1)),
                id(teamWorkspace));
        assertThat(facts)
                .singleElement()
                .satisfies(fact -> assertThat(fact.path("keepUntilDay").longValue())
                        .as("the project's own keep-until, which the version now has")
                        .isEqualTo(LocalDate.ofInstant(keepUntil(endsOn), ZoneOffset.UTC)
                                .toEpochDay()));
    }

    /** A submit to T waits for a change of T's end and then reads it: its version ends at T's keep-until. */
    @Test
    void shouldWaitForAProjectEndChangeAndThenEndTheVersionAtItsKeepUntil() throws Exception {
        LocalDate endsOn = today().plusDays(3);
        var holding =
                HeldTransaction.holdIn(transactions, jdbc, () -> workEnds.set(id(teamWorkspace), t, endsOn, null));

        var submitting = CompletableFuture.supplyAsync(() -> submit(teamWorkspace, t, p3, "figma-v1.json"));
        holding.commitAfter(submitting);

        assertThat(submitting.get(20, TimeUnit.SECONDS).expiresAt()).isEqualTo(keepUntil(endsOn));
    }

    /** Each set and each clear that removed an end records a fact for recovery that names its team project. */
    @Test
    void shouldRecordEachProjectEndChangeWithItsTeamProject() {
        LocalDate endsOn = LocalDate.of(2099, 2, 28);
        put(teamWorkspace, t, endsOn, null).expectStatus().isOk().expectBody(Void.class);
        delete(teamWorkspace, t).expectStatus().isNoContent().expectBody(Void.class);

        List<JsonNode> facts = jdbc.query(
                "SELECT refs::text FROM privacy_journal WHERE kind = 'TEAM_WORK_END_CHANGED'"
                        + " AND (refs ->> 'workspaceId')::bigint = ? ORDER BY id",
                (row, index) -> mapper.readTree(row.getString(1)),
                id(teamWorkspace));
        assertThat(facts).hasSize(2);
        for (JsonNode fact : facts) {
            assertThat(fact.path("endScope").stringValue()).isEqualTo("TEAM_PROJECT");
            assertThat(fact.path("teamId").stringValue()).isEqualTo(t.toString());
        }
        assertThat(facts.get(0).path("cleared").booleanValue()).isFalse();
        assertThat(facts.get(0).path("endsOnDay").longValue()).isEqualTo(endsOn.toEpochDay());
        assertThat(facts.get(0).path("keepUntilDay").longValue())
                .isEqualTo(LocalDate.of(2099, 8, 29).toEpochDay());
        assertThat(facts.get(1).path("cleared").booleanValue()).isTrue();
        assertThat(facts.get(1).has("endsOnDay")).isFalse();
    }

    /** A removed team project and a purged workspace keep no project end. */
    @Test
    void shouldDeleteAProjectEndWithItsRemovedTeamProjectAndWithAPurgedWorkspace() {
        put(teamWorkspace, t, today().plusDays(5), null).expectStatus().isOk().expectBody(Void.class);
        put(teamWorkspace, v, today().plusDays(5), null).expectStatus().isOk().expectBody(Void.class);

        client.delete()
                .uri("/workspaces/{slug}/admin/team-projects/{teamId}", teamWorkspace.getWorkspaceSlug(), t)
                .headers(headers -> headers.setBearerAuth(token(admin)))
                .exchange()
                .expectStatus()
                .isNoContent()
                .expectBody(Void.class);
        assertThat(stored(teamWorkspace, t)).isNull();
        assertThat(stored(teamWorkspace, v)).isNotNull();

        lifecycle.purgeWorkspace(teamWorkspace.getWorkspaceSlug());
        assertThat(stored(teamWorkspace, v)).isNull();
    }

    private WebTestClient.ResponseSpec put(
            Workspace workspace, UUID team, LocalDate endsOn, @Nullable TeamWorkShorteningDTO confirm) {
        return put(workspace, token(admin), team, endsOn, confirm);
    }

    private WebTestClient.ResponseSpec put(
            Workspace workspace, long account, UUID team, LocalDate endsOn, @Nullable TeamWorkShorteningDTO confirm) {
        return put(workspace, token(account), team, endsOn, confirm);
    }

    private WebTestClient.ResponseSpec put(
            Workspace workspace, String token, UUID team, LocalDate endsOn, @Nullable TeamWorkShorteningDTO confirm) {
        Map<String, Object> body = new HashMap<>();
        body.put("endsOn", endsOn.toString());
        if (confirm != null) body.put("confirm", confirm);
        return client.put()
                .uri(ROUTE, workspace.getWorkspaceSlug(), team)
                .headers(headers -> headers.setBearerAuth(token))
                .bodyValue(body)
                .exchange();
    }

    private void putWorkspace(Workspace workspace, long account, LocalDate endsOn, long versionsShortened) {
        client.put()
                .uri(WORKSPACE_ROUTE, workspace.getWorkspaceSlug())
                .headers(headers -> headers.setBearerAuth(token(account)))
                .bodyValue(Map.of(
                        "defaultProjectEndsOn", endsOn.toString(), "confirm", shortening(versionsShortened, endsOn)))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(Void.class);
    }

    private WebTestClient.ResponseSpec delete(Workspace workspace, UUID team) {
        return delete(workspace, token(admin), team);
    }

    private WebTestClient.ResponseSpec delete(Workspace workspace, String token, UUID team) {
        return client.delete()
                .uri(ROUTE, workspace.getWorkspaceSlug(), team)
                .headers(headers -> headers.setBearerAuth(token))
                .exchange();
    }

    private static TeamProjectWorkEndDTO read(WebTestClient.ResponseSpec response) {
        return Objects.requireNonNull(response.expectStatus()
                .isOk()
                .expectBody(TeamProjectWorkEndDTO.class)
                .returnResult()
                .getResponseBody());
    }

    private TeamProjectWorkEndDTO read(Workspace workspace, UUID team) {
        return read(client.get()
                .uri(ROUTE, workspace.getWorkspaceSlug(), team)
                .headers(headers -> headers.setBearerAuth(token(admin)))
                .exchange());
    }

    private void read(Workspace workspace, UUID team, String token, int status) {
        client.get()
                .uri(ROUTE, workspace.getWorkspaceSlug(), team)
                .headers(headers -> headers.setBearerAuth(token))
                .exchange()
                .expectStatus()
                .isEqualTo(status)
                .expectBody(Void.class);
    }

    private Submitted submit(Workspace workspace, UUID team, long account, String fixture) {
        return submissions.submit(
                new Sender(id(workspace), team, account),
                CaptureRoute.PLUGIN_CAPTURE,
                new Draft(null, BOARD, "figma-selection/1", document(fixture), "Cup return", null, null, null),
                UUID.randomUUID());
    }

    private static byte[] document(String fixture) {
        try {
            return new ClassPathResource("team-review/" + fixture).getContentAsByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static void assertRefused(Runnable call, Reason reason) {
        assertThatThrownBy(call::run)
                .isInstanceOfSatisfying(
                        TeamSubmissionRefusedException.class,
                        refused -> assertThat(refused.reason()).isEqualTo(reason));
    }

    private Workspace teamWorkspace(String name) {
        Workspace workspace = WorkspaceTestFixtures.activeWorkspace(
                name + "-" + UUID.randomUUID().toString().substring(0, 8));
        workspace.setPublicActivityEnabled(false);
        Workspace saved = workspaces.save(workspace);
        jdbc.update("UPDATE workspace SET team_mentor_enabled = true WHERE id = ?", saved.getId());
        return saved;
    }

    private long member(Workspace workspace, String name, WorkspaceRole role) {
        long account = Objects.requireNonNull(persistAccount(name).getId());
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

    private UUID version(Workspace workspace, long item, long submitter, String expiresIn) {
        UUID version = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO team_item_version(id, workspace_id, item_id, sequence_number, submitted_by, submitted_at,"
                        + " request_key, state, expires_at) VALUES (?, ?, ?, 1, ?, now(), gen_random_uuid(),"
                        + " 'AVAILABLE', date_trunc('second', clock_timestamp()) + CAST(? AS interval))",
                version,
                id(workspace),
                item,
                submitter,
                expiresIn);
        return version;
    }

    private UUID versionEndingAt(Workspace workspace, long item, long submitter, Instant expiresAt) {
        UUID version = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO team_item_version(id, workspace_id, item_id, sequence_number, submitted_by, submitted_at,"
                        + " request_key, state, expires_at) VALUES (?, ?, ?, 1, ?, now(), gen_random_uuid(),"
                        + " 'AVAILABLE', ?)",
                version,
                id(workspace),
                item,
                submitter,
                Timestamp.from(expiresAt));
        return version;
    }

    private byte[] snapshotContent(UUID version) {
        return Objects.requireNonNull(
                jdbc.queryForObject("SELECT content FROM team_snapshot WHERE version_id = ?", byte[].class, version));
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

    private long snapshots(UUID version) {
        return count("SELECT count(*) FROM team_snapshot WHERE version_id = ?", version);
    }

    private @Nullable LocalDate stored(Workspace workspace, UUID team) {
        List<LocalDate> dates = jdbc.query(
                "SELECT ends_on FROM team_project_work_end WHERE workspace_id = ? AND team_id = ?",
                (rs, row) -> rs.getObject(1, LocalDate.class),
                id(workspace),
                team);
        return dates.isEmpty() ? null : dates.getFirst();
    }

    private Instant updatedAt(Workspace workspace, UUID team) {
        return Objects.requireNonNull(jdbc.queryForObject(
                        "SELECT updated_at FROM team_project_work_end WHERE workspace_id = ? AND team_id = ?",
                        Timestamp.class,
                        id(workspace),
                        team))
                .toInstant();
    }

    private @Nullable LocalDate workspaceEnd(Workspace workspace) {
        List<LocalDate> dates = jdbc.query(
                "SELECT default_project_ends_on FROM team_work_retention WHERE workspace_id = ?",
                (rs, row) -> rs.getObject(1, LocalDate.class),
                id(workspace));
        return dates.isEmpty() ? null : dates.getFirst();
    }

    /** The team project's work end audit rows, oldest first. */
    private List<Map<String, @Nullable Object>> audit(UUID team) {
        return jdbc.queryForList(
                "SELECT action, old_value, new_value FROM config_audit_event"
                        + " WHERE entity_type = 'TEAM_PROJECT_WORK_END' AND entity_id = ? ORDER BY occurred_at, id",
                team.toString());
    }

    private long count(String sql, Object... arguments) {
        return Objects.requireNonNull(jdbc.queryForObject(sql, Long.class, arguments));
    }

    /** The confirmation of an end that shortens this many versions, none of them at once. */
    private static TeamWorkShorteningDTO shortening(long versions, LocalDate endsOn) {
        return new TeamWorkShorteningDTO(versions, 0L, keepUntil(endsOn));
    }

    /** The confirmation of a past end that ends one version at once. */
    private static TeamWorkShorteningDTO endingNow(LocalDate endsOn) {
        return new TeamWorkShorteningDTO(1L, 1L, keepUntil(endsOn));
    }

    private static Instant keepUntil(LocalDate endsOn) {
        return TeamWorkRetentionService.keepUntil(endsOn, Period.ofMonths(6));
    }

    private static LocalDate today() {
        return LocalDate.now(ZoneOffset.UTC);
    }

    private static long id(Workspace workspace) {
        return Objects.requireNonNull(workspace.getId());
    }

    private static String token(long account) {
        return "mock-jwt-member-" + account;
    }
}
