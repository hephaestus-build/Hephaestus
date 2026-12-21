package de.tum.cit.aet.hephaestus.operations.settings;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.groups.Tuple.tuple;

import de.tum.cit.aet.hephaestus.delivery.action.ActionKind;
import de.tum.cit.aet.hephaestus.delivery.action.RestoreBarrierReport.Outcome;
import de.tum.cit.aet.hephaestus.delivery.action.RestoreBarrierReport.RestoreBarrierDTO;
import de.tum.cit.aet.hephaestus.delivery.action.RestoreBarrierReport.RestoreOutcomeCountDTO;
import de.tum.cit.aet.hephaestus.delivery.action.RestoreBarrierReport.RestoreSendDTO;
import de.tum.cit.aet.hephaestus.delivery.action.RestoreBarrierReport.State;
import de.tum.cit.aet.hephaestus.operations.settings.RestoreBarrierAdminController.RestoreChecksStoppedDTO;
import de.tum.cit.aet.hephaestus.testconfig.AuditedRequestCheck;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;

/**
 * What an instance admin sees of the restore barrier and how they stop its checks (#5026). The rows are written as a
 * restore leaves them; no scheduler runs in tests, so only the calls under test change them.
 */
class RestoreBarrierAdminControllerIntegrationTest extends AbstractWorkspaceIntegrationTest {
    private static final String URI = "/admin/restore-barrier";

    @Autowired
    private WebTestClient webTestClient;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private JdbcTemplate jdbc;

    private long adminId;
    private Workspace team;

    @BeforeEach
    void anInstanceAdminAndATeam() {
        adminId = Objects.requireNonNull(persistInstanceAdmin("Restore admin").getId());
        team = workspaces.save(WorkspaceTestFixtures.activeWorkspace("restore-" + UUID.randomUUID()));
    }

    @AfterEach
    void lowerTheBarrier() {
        jdbc.update("DELETE FROM restore_barrier");
    }

    @Test
    void shouldRefuseEveryoneButAnInstanceAdmin() {
        raise();
        UUID pending = live(ActionKind.SLACK_JOIN, "PENDING");
        long memberId = Objects.requireNonNull(persistAccount("Member").getId());
        long workspaceAdminId =
                Objects.requireNonNull(persistAccount("Workspace admin").getId());
        jdbc.update(
                "INSERT INTO membership (workspace_id, account_id, role, role_source) VALUES (?, ?, 'ADMIN', 'PERSON')",
                team.getId(),
                workspaceAdminId);

        webTestClient.get().uri(URI).exchange().expectStatus().isUnauthorized();
        for (long accountId : new long[] {memberId, workspaceAdminId}) {
            String token = "mock-jwt-member-" + accountId;
            webTestClient
                    .get()
                    .uri(URI)
                    .headers(headers -> headers.setBearerAuth(token))
                    .exchange()
                    .expectStatus()
                    .isForbidden();
            webTestClient
                    .post()
                    .uri(URI + "/stop-checks")
                    .headers(headers -> headers.setBearerAuth(token))
                    .exchange()
                    .expectStatus()
                    .isForbidden();
        }

        assertThat(outcome(pending)).isEqualTo("PENDING");
    }

    @Test
    void shouldReportNoBarrierBeforeARestore() {
        RestoreBarrierDTO barrier = get(null, 200);

        assertThat(barrier.state()).isEqualTo(State.NONE);
        assertThat(barrier.counts()).isEmpty();
        assertThat(barrier.sends().content()).isEmpty();
    }

    @Test
    void shouldListTheMarkedSendsInPagesWhileTheBarrierIsUp() {
        raise();
        UUID pending = live(ActionKind.SLACK_JOIN, "PENDING");
        // A send that the barrier did not mark is not listed.
        jdbc.update("""
                INSERT INTO agent_action (id, kind, lane_key, idempotency_key, delivery_key, state, payload, max_attempts,
                  next_attempt_at, created_at, updated_at)
                VALUES (gen_random_uuid(), 'FILE_ISSUE', 'lane:unmarked', 'key:unmarked', 'delivery:unmarked',
                  'ADMITTED', '{}'::jsonb, 3, now(), clock_timestamp(), now())
                """);
        UUID unproven = ended(ActionKind.SLACK_JOIN, team.getId(), "UNCERTAIN", "RESTORE_UNPROVEN", "UNPROVEN");

        RestoreBarrierDTO first = get(null, 1);

        assertThat(first.state()).isEqualTo(State.UP);
        assertThat(first.liftedAt()).isNull();
        assertThat(first.liftCounts()).isNull();
        assertThat(first.someNotListed()).isFalse();
        assertThat(first.counts())
                .containsExactly(
                        new RestoreOutcomeCountDTO(Outcome.PENDING, 1),
                        new RestoreOutcomeCountDTO(Outcome.UNPROVEN, 1));
        assertThat(first.sends().content())
                .extracting(
                        RestoreSendDTO::id,
                        RestoreSendDTO::kind,
                        RestoreSendDTO::outcome,
                        RestoreSendDTO::workspaceSlug)
                .containsExactly(tuple(pending, ActionKind.SLACK_JOIN, Outcome.PENDING, team.getWorkspaceSlug()));
        assertThat(first.sends().nextCursor()).isNotNull();

        RestoreBarrierDTO second = get(first.sends().nextCursor(), 1);

        assertThat(second.sends().content()).extracting(RestoreSendDTO::id).containsExactly(unproven);
        assertThat(second.sends().nextCursor()).isNull();
    }

    @Test
    void shouldStopEachPendingCheckOnceAndLiftTheBarrierWhenNoneIsLeft() {
        raise();
        UUID first = live(ActionKind.SLACK_JOIN, "PENDING");
        UUID second = live(ActionKind.SLACK_JOIN, "PENDING");
        UUID absent = live(ActionKind.SLACK_JOIN, "ABSENT");

        RestoreChecksStoppedDTO stopped = stop();

        assertThat(stopped).isEqualTo(new RestoreChecksStoppedDTO(2, 0));
        for (UUID id : List.of(first, second))
            assertThat(jdbc.queryForMap(
                            "SELECT state, stop_reason, restore_outcome, restore_reason, payload FROM agent_action WHERE id = ?",
                            id))
                    .containsEntry("state", "UNCERTAIN")
                    .containsEntry("stop_reason", "RESTORE_UNPROVEN")
                    .containsEntry("restore_outcome", "UNPROVEN")
                    .containsEntry("restore_reason", "checks-stopped")
                    .containsEntry("payload", null);
        assertThat(outcome(absent)).isEqualTo("ABSENT");
        assertThat(jdbc.queryForObject("SELECT state FROM agent_action WHERE id = ?", String.class, absent))
                .isEqualTo("ADMITTED");
        assertThat(audits()).containsExactly("{\"stopped\":2,\"stillPending\":0}");

        RestoreBarrierDTO lifted = get(null, 200);
        assertThat(lifted.state()).isEqualTo(State.LIFTED);
        assertThat(lifted.liftCounts())
                .containsExactly(
                        new RestoreOutcomeCountDTO(Outcome.ABSENT, 1), new RestoreOutcomeCountDTO(Outcome.UNPROVEN, 2));

        assertThat(stop()).isEqualTo(new RestoreChecksStoppedDTO(0, 0));
        AuditedRequestCheck.acceptUnchanged(RestoreBarrierAdminController.class, "stopChecks");
        assertThat(audits()).hasSize(1);
    }

    @Test
    void shouldLeaveACheckUnderALiveAttemptLeasePending() {
        raise();
        UUID executing = live(ActionKind.SLACK_JOIN, "PENDING", "EXECUTING");

        assertThat(stop()).isEqualTo(new RestoreChecksStoppedDTO(0, 1));

        AuditedRequestCheck.acceptUnchanged(RestoreBarrierAdminController.class, "stopChecks");
        assertThat(outcome(executing)).isEqualTo("PENDING");
        assertThat(get(null, 200).state()).isEqualTo(State.UP);
    }

    @Test
    void shouldSayThatSomeSendsAreNoLongerListedAfterTheyWereDeleted() {
        raise();
        ended(ActionKind.SLACK_JOIN, team.getId(), "UNCERTAIN", "RESTORE_UNPROVEN", "UNPROVEN");
        jdbc.update("UPDATE restore_barrier SET lifted_at = now(), lift_counts = '{\"UNPROVEN\": 2}'::jsonb");

        RestoreBarrierDTO barrier = get(null, 200);

        assertThat(barrier.state()).isEqualTo(State.LIFTED);
        assertThat(barrier.someNotListed()).isTrue();
        assertThat(barrier.counts()).containsExactly(new RestoreOutcomeCountDTO(Outcome.UNPROVEN, 1));
        assertThat(barrier.sends().content()).hasSize(1);
    }

    private void raise() {
        jdbc.update("INSERT INTO restore_barrier (id, held_since) VALUES (1, now() - interval '1 minute')");
    }

    /** A live send that the barrier marked. A pending one waits a day for its check, so nothing else checks it. */
    private UUID live(ActionKind kind, String outcome) {
        return live(kind, outcome, "ADMITTED");
    }

    /** An executing send holds a live attempt lease, as one that ran when the restore raised the barrier. */
    private UUID live(ActionKind kind, String outcome, String state) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                """
                INSERT INTO agent_action (id, workspace_id, kind, lane_key, idempotency_key, delivery_key, state, payload,
                  attempts, lease_epoch, leased_until, max_attempts, next_attempt_at, created_at, updated_at,
                  restore_barrier_at, restore_outcome, check_after)
                SELECT ?, ?, ?, ?, ?, ?, ?, '{}'::jsonb, CASE WHEN ? = 'EXECUTING' THEN 1 ELSE 0 END,
                  CASE WHEN ? = 'EXECUTING' THEN 1 ELSE 0 END,
                  CASE WHEN ? = 'EXECUTING' THEN now() + interval '1 hour' END, 3, now(), clock_timestamp(), now(),
                  held_since, ?, CASE WHEN ? = 'PENDING' THEN now() + interval '1 day' END
                  FROM restore_barrier
                """,
                id,
                team.getId(),
                kind.name(),
                "lane:" + id,
                "key:" + id,
                "delivery:" + id,
                state,
                state,
                state,
                state,
                outcome,
                outcome);
        return id;
    }

    private UUID ended(ActionKind kind, @Nullable Long workspace, String state, String stopReason, String outcome) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                """
                INSERT INTO agent_action (id, workspace_id, kind, lane_key, idempotency_key, delivery_key, state,
                  stop_reason, max_attempts, next_attempt_at, created_at, updated_at, ended_at, restore_barrier_at,
                  restore_outcome)
                SELECT ?, ?, ?, ?, ?, ?, ?, ?, 3, now(), clock_timestamp(), now(), now(), held_since, ?
                  FROM restore_barrier
                """,
                id,
                workspace,
                kind.name(),
                "lane:" + id,
                "key:" + id,
                "delivery:" + id,
                state,
                stopReason,
                outcome);
        return id;
    }

    private @Nullable String outcome(UUID id) {
        return jdbc.queryForObject("SELECT restore_outcome FROM agent_action WHERE id = ?", String.class, id);
    }

    private List<@Nullable String> audits() {
        return jdbc.queryForList(
                "SELECT details FROM auth_event WHERE event_type = 'RESTORE_CHECKS_STOPPED'"
                        + " AND acting_account_id = ? AND result = 'SUCCESS' ORDER BY id",
                String.class,
                adminId);
    }

    private RestoreBarrierDTO get(@Nullable String cursor, int size) {
        return Objects.requireNonNull(webTestClient
                .get()
                .uri(builder -> builder.path(URI)
                        .queryParamIfPresent("cursor", Optional.ofNullable(cursor))
                        .queryParam("size", size)
                        .build())
                .headers(headers -> headers.setBearerAuth("mock-jwt-admin-" + adminId))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(RestoreBarrierDTO.class)
                .returnResult()
                .getResponseBody());
    }

    private RestoreChecksStoppedDTO stop() {
        return Objects.requireNonNull(webTestClient
                .post()
                .uri(URI + "/stop-checks")
                .headers(headers -> headers.setBearerAuth("mock-jwt-admin-" + adminId))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(RestoreChecksStoppedDTO.class)
                .returnResult()
                .getResponseBody());
    }
}
