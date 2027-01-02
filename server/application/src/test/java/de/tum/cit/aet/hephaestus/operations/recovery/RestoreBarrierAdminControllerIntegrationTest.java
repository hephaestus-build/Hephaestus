package de.tum.cit.aet.hephaestus.operations.recovery;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.groups.Tuple.tuple;

import de.tum.cit.aet.hephaestus.context.commands.action.ActionKind;
import de.tum.cit.aet.hephaestus.context.commands.action.RestoreBarrierReport.Outcome;
import de.tum.cit.aet.hephaestus.context.commands.action.RestoreBarrierReport.RestoreBarrierDTO;
import de.tum.cit.aet.hephaestus.context.commands.action.RestoreBarrierReport.RestoreOutcomeCountDTO;
import de.tum.cit.aet.hephaestus.context.commands.action.RestoreBarrierReport.RestoreSendDTO;
import de.tum.cit.aet.hephaestus.context.commands.action.RestoreBarrierReport.State;
import de.tum.cit.aet.hephaestus.context.commands.action.SlackMessageAdapter;
import de.tum.cit.aet.hephaestus.context.commands.spi.FeedbackSendAction;
import de.tum.cit.aet.hephaestus.context.integrations.slack.access.channel.SlackChannelJoinActions;
import de.tum.cit.aet.hephaestus.context.integrations.slack.access.channel.SlackConsentAnnouncement;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.delivery.FeedbackSendAdapter;
import de.tum.cit.aet.hephaestus.operations.recovery.RestoreBarrierAdminController.RestoreChecksStoppedDTO;
import de.tum.cit.aet.hephaestus.operations.recovery.RestoreBarrierAdminController.StopRestoreChecksRequestDTO;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.platform.web.errors.ProblemType;
import de.tum.cit.aet.hephaestus.testconfig.AuditedRequestCheck;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.TestAuthUtils;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.time.Instant;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.StatusAssertions;
import org.springframework.test.web.reactive.server.WebTestClient;

/**
 * What an instance admin sees of the restore barrier, how they stop checks and how they hold sends again.
 * No scheduler runs in tests, so only the calls under test change the rows.
 */
class RestoreBarrierAdminControllerIntegrationTest extends AbstractWorkspaceIntegrationTest {
    private static final String URI = "/admin/restore-barrier";

    @Autowired
    private WebTestClient webTestClient;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    @FixtureSql.Rows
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
        UUID pending = live(SlackChannelJoinActions.KIND, "PENDING");
        long memberId = Objects.requireNonNull(persistAccount("Member").getId());
        long workspaceAdminId =
                Objects.requireNonNull(persistAccount("Workspace admin").getId());
        jdbc.update(
                "INSERT INTO membership (workspace_id, account_id, role, role_source) VALUES (?, ?, 'ADMIN', 'PERSON')",
                team.getId(),
                workspaceAdminId);

        var body = new StopRestoreChecksRequestDTO(heldSince());
        webTestClient.get().uri(URI).exchange().expectStatus().isUnauthorized();
        webTestClient
                .post()
                .uri(URI + "/stop-checks")
                .headers(TestAuthUtils.withCsrf(TestAuthUtils.fetchCsrfToken(webTestClient)))
                .bodyValue(body)
                .exchange()
                .expectStatus()
                .isUnauthorized();
        for (long accountId : new long[] {memberId, workspaceAdminId}) {
            String token = "mock-jwt-member-" + accountId;
            confirm(Map.of("heldSince", heldSince().toString()), token)
                    .expectStatus()
                    .isForbidden();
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
                    .bodyValue(body)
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
    void shouldRefuseAPageSizeOutOfRangeAndACursorItDidNotWrite() {
        raise();

        for (String query : List.of("size=0", "size=201", "cursor=not-a-cursor"))
            webTestClient
                    .get()
                    .uri(URI + "?" + query)
                    .headers(headers -> headers.setBearerAuth("mock-jwt-admin-" + adminId))
                    .exchange()
                    .expectStatus()
                    .isBadRequest();
    }

    @Test
    void shouldNameNoPersonalSpace() {
        raise();
        long owner = Objects.requireNonNull(persistAccount("Personal owner").getId());
        UUID personal = live(SlackChannelJoinActions.KIND, "PENDING", "ADMITTED", personalSpace(owner));

        assertThat(get(null, 200).sends().content())
                .extracting(RestoreSendDTO::id, RestoreSendDTO::workspaceSlug)
                .containsExactly(tuple(personal, null));
    }

    @Test
    void shouldSayWhatAHeldCommentOnTheWorkDoes() {
        raise();
        UUID removal = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO agent_action (id, workspace_id, kind, operation, lane_key, idempotency_key, delivery_key,
                  state, payload, max_attempts, next_attempt_at, created_at, updated_at, restore_barrier_at,
                  restore_outcome, wanted, seen)
                SELECT ?, ?, 'WORK_COMMENT', 'RETRACT', 'lane:removal', 'key:removal', 'delivery:removal',
                  'ADMITTED', '{}'::jsonb, 3, now(), clock_timestamp(), now(), held_since, 'REPEATS', 'PRESENT', 'NOTHING'
                  FROM restore_barrier
                """, removal, team.getId());
        UUID join = live(SlackChannelJoinActions.KIND, "PENDING");

        assertThat(get(null, 200).sends().content())
                .extracting(RestoreSendDTO::id, RestoreSendDTO::kind, RestoreSendDTO::operation)
                .containsExactly(
                        tuple(removal, FeedbackSendAdapter.KIND.name(), FeedbackSendAction.RETRACT),
                        tuple(join, SlackChannelJoinActions.KIND.name(), null));
    }

    @Test
    void shouldListTheMarkedSendsInPagesWhileTheBarrierIsUp() {
        raise();
        UUID pending = live(SlackChannelJoinActions.KIND, "PENDING");
        // A send that the barrier did not mark is not listed.
        jdbc.update("""
                INSERT INTO agent_action (id, kind, lane_key, idempotency_key, delivery_key, state, payload, max_attempts,
                  next_attempt_at, created_at, updated_at, wanted, seen)
                VALUES (gen_random_uuid(), 'EMAIL', 'lane:unmarked', 'key:unmarked', 'delivery:unmarked',
                  'ADMITTED', '{}'::jsonb, 3, now(), clock_timestamp(), now(), 'PRESENT', 'NOTHING')
                """);
        UUID unproven = ended(SlackChannelJoinActions.KIND, team.getId(), "UNCERTAIN", "RESTORE_UNPROVEN", "UNPROVEN");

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
                .containsExactly(
                        tuple(pending, SlackChannelJoinActions.KIND.name(), Outcome.PENDING, team.getWorkspaceSlug()));
        assertThat(first.sends().nextCursor()).isNotNull();

        RestoreBarrierDTO second = get(first.sends().nextCursor(), 1);

        assertThat(second.sends().content()).extracting(RestoreSendDTO::id).containsExactly(unproven);
        assertThat(second.sends().nextCursor()).isNull();
    }

    @Test
    void shouldKeepTheHoldAfterStoppingChecksUntilTheAdminConfirms() {
        raise();
        UUID first = live(SlackChannelJoinActions.KIND, "PENDING");
        UUID second = live(SlackChannelJoinActions.KIND, "PENDING");
        UUID absent = live(SlackChannelJoinActions.KIND, "ABSENT");
        Instant heldSince = heldSince();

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
        assertThat(audits()).containsExactly("{\"heldSince\":\"" + heldSince + "\",\"checks\":2}");

        assertThat(get(null, 200).state()).isEqualTo(State.UP);
        confirm(heldSince.plusNanos(1)).expectStatus().isEqualTo(409);
        confirm(heldSince).expectStatus().isNoContent();
        confirm(heldSince).expectStatus().isEqualTo(409);
        assertThat(jdbc.queryForList("""
                SELECT details::jsonb ->> 'heldSince' FROM auth_event
                 WHERE event_type = 'RESTORE_HOLD_CONFIRMED' AND acting_account_id = ? AND result = 'SUCCESS'
                """, String.class, adminId)).containsExactly(heldSince.toString());
        RestoreBarrierDTO lifted = get(null, 200);
        assertThat(lifted.state()).isEqualTo(State.LIFTED);
        assertThat(lifted.liftCounts())
                .containsExactly(
                        new RestoreOutcomeCountDTO(Outcome.ABSENT, 1), new RestoreOutcomeCountDTO(Outcome.UNPROVEN, 2));

        // The barrier is lifted, so a second stop names a barrier that no longer holds.
        stopConflict(heldSince);
        assertThat(audits()).hasSize(1);
    }

    @Test
    void shouldCommitTheNewHoldWithAnAuditOfTheSendsItMarked() {
        raise();
        UUID stopped = live(SlackChannelJoinActions.KIND, "PENDING");
        UUID first = live(SlackChannelJoinActions.KIND, "ABSENT");
        UUID second = live(SlackChannelJoinActions.KIND, "ABSENT");
        assertThat(stop()).isEqualTo(new RestoreChecksStoppedDTO(1, 0));
        confirm(heldSince()).expectStatus().isNoContent();
        var lifted = get(null, 200);
        hold(lifted)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.state")
                .doesNotHaveJsonPath()
                .jsonPath("$.marked")
                .isEqualTo(2)
                .jsonPath("$.heldSince")
                .isEqualTo(heldSince().toString());

        var held = get(null, 200);
        assertThat(held.state()).isEqualTo(State.UP);
        assertThat(held.liftedAt()).isNull();
        assertThat(held.liftCounts()).isNull();
        assertThat(Objects.requireNonNull(held.heldSince())).isAfter(Objects.requireNonNull(lifted.liftedAt()));
        assertThat(held.sends().content())
                .extracting(RestoreSendDTO::id, RestoreSendDTO::outcome)
                .containsExactlyInAnyOrder(tuple(first, Outcome.PENDING), tuple(second, Outcome.PENDING));
        assertThat(outcome(stopped)).isEqualTo("UNPROVEN");
        assertHoldAudit(lifted, held);

        hold(lifted).expectStatus().isEqualTo(409).expectBody(Void.class);
        assertThat(get(null, 200)).isEqualTo(held);
        assertThat(holdAudits()).hasSize(1);
    }

    @Test
    void shouldRejectAMissingActiveOrChangedHoldWithoutWriting() {
        raise();
        UUID send = live(SlackChannelJoinActions.KIND, "ABSENT");
        var active = get(null, 200);
        hold(active).expectStatus().isEqualTo(409).expectBody(Void.class);
        assertThat(get(null, 200)).isEqualTo(active);

        jdbc.update("UPDATE restore_barrier SET lifted_at = clock_timestamp(), lift_counts = '{}'::jsonb");
        var lifted = get(null, 200);
        hold(active).expectStatus().isEqualTo(409).expectBody(Void.class);
        var body = holdRequest(lifted);
        body.put(
                "liftedAt",
                Objects.requireNonNull(lifted.liftedAt()).minusNanos(1000).toString());
        hold(body, "mock-jwt-admin-" + adminId).expectStatus().isEqualTo(409).expectBody(Void.class);
        body = holdRequest(lifted);
        body.put(
                "heldSince",
                Objects.requireNonNull(lifted.heldSince()).minusNanos(1000).toString());
        hold(body, "mock-jwt-admin-" + adminId).expectStatus().isEqualTo(409).expectBody(Void.class);
        assertThat(get(null, 200)).isEqualTo(lifted);

        jdbc.update("DELETE FROM restore_barrier");
        hold(lifted).expectStatus().isEqualTo(409).expectBody(Void.class);
        assertThat(get(null, 200).state()).isEqualTo(State.NONE);
        assertThat(outcome(send)).isEqualTo("ABSENT");
        assertThat(holdAudits()).isEmpty();
    }

    @Test
    void shouldHoldAnEmptyOutboxByTheExactLiftTime() {
        String start = "2026-12-01T10:00:00.123456Z";
        String lift = "2026-12-01T10:01:00.654321Z";
        jdbc.update("""
                INSERT INTO restore_barrier (id, held_since, lifted_at, lift_counts)
                VALUES (1, CAST(? AS timestamptz), CAST(? AS timestamptz), '{}'::jsonb)
                """, start, lift);
        String token = "mock-jwt-admin-" + adminId;
        webTestClient
                .get()
                .uri(URI)
                .headers(headers -> headers.setBearerAuth(token))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.heldSince")
                .isEqualTo(start)
                .jsonPath("$.liftedAt")
                .isEqualTo(lift);
        hold(Map.of("heldSince", start, "liftedAt", "2026-12-01T10:01:00.654Z"), token)
                .expectStatus()
                .isEqualTo(409)
                .expectBody(Void.class);
        assertThat(holdAudits()).isEmpty();
        var lifted = get(null, 200);
        hold(Map.of("heldSince", start, "liftedAt", lift), token)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.marked")
                .isEqualTo(0);
        var held = get(null, 200);
        assertThat(held.state()).isEqualTo(State.UP);
        assertThat(held.sends().content()).isEmpty();
        assertHoldAudit(lifted, held);
    }

    @Test
    void shouldRequireAnInstanceAdminWithARecentSignInToHoldSends() {
        raise();
        live(SlackChannelJoinActions.KIND, "ABSENT");
        jdbc.update("UPDATE restore_barrier SET lifted_at = clock_timestamp(), lift_counts = '{}'::jsonb");
        var lifted = get(null, 200);
        long workspaceAdmin =
                Objects.requireNonNull(persistAccount("Workspace admin").getId());
        jdbc.update(
                "INSERT INTO membership (workspace_id, account_id, role, role_source) VALUES (?, ?, 'ADMIN', 'PERSON')",
                team.getId(),
                workspaceAdmin);
        var body = holdRequest(lifted);
        webTestClient
                .post()
                .uri(URI + "/hold")
                .headers(TestAuthUtils.withCsrf(TestAuthUtils.fetchCsrfToken(webTestClient)))
                .bodyValue(body)
                .exchange()
                .expectStatus()
                .isUnauthorized()
                .expectBody(Void.class);
        hold(body, "mock-jwt-member-" + workspaceAdmin)
                .expectStatus()
                .isForbidden()
                .expectBody(Void.class);
        hold(body, "mock-jwt-stale-admin-" + adminId)
                .expectStatus()
                .isForbidden()
                .expectBody()
                .jsonPath("$.type")
                .isEqualTo(ProblemType.STEP_UP_REQUIRED.uri().toString());
        assertThat(get(null, 200)).isEqualTo(lifted);
        assertThat(holdAudits()).isEmpty();
        assertThat(jdbc.queryForList(
                        "SELECT result FROM auth_event WHERE event_type = 'RESTORE_HOLD_RAISED'"
                                + " AND acting_account_id = ?",
                        String.class,
                        adminId))
                .containsExactly("FAILURE");
    }

    @Test
    void shouldRollBackTheRaiseAndItsMarksWhenTheAuditInsertFails() {
        raise();
        UUID send = live(SlackChannelJoinActions.KIND, "ABSENT");
        jdbc.update("UPDATE restore_barrier SET lifted_at = clock_timestamp(), lift_counts = '{}'::jsonb");
        var lifted = get(null, 200);
        var owner = PostgreSQLTestContainer.ownerJdbc();
        owner.execute("""
                CREATE FUNCTION test_refuse_hold() RETURNS trigger LANGUAGE plpgsql AS $$
                BEGIN
                    IF EXISTS (SELECT 1 FROM agent_action WHERE id = '%s' AND restore_outcome = 'PENDING')
                    THEN RAISE EXCEPTION 'test refuses the hold audit after the mark'; END IF;
                    RETURN NEW;
                END $$;
                CREATE TRIGGER test_refuse_hold BEFORE INSERT ON auth_event
                    FOR EACH ROW WHEN (NEW.acting_account_id = %d AND NEW.event_type = 'RESTORE_HOLD_RAISED')
                    EXECUTE FUNCTION test_refuse_hold();
                """.formatted(send, adminId));
        try {
            hold(lifted).expectStatus().isEqualTo(503).expectBody(Void.class);
        } finally {
            owner.execute("DROP TRIGGER test_refuse_hold ON auth_event; DROP FUNCTION test_refuse_hold();");
        }
        assertThat(get(null, 200)).isEqualTo(lifted);
        assertThat(outcome(send)).isEqualTo("ABSENT");
        assertThat(holdAudits()).isEmpty();
    }

    private void assertHoldAudit(RestoreBarrierDTO previous, RestoreBarrierDTO held) {
        assertThat(holdAudits())
                .singleElement()
                .satisfies(row -> assertThat(row)
                        .containsEntry(
                                "held_since",
                                Objects.requireNonNull(held.heldSince()).toString())
                        .containsEntry("marked", held.sends().content().size())
                        .containsEntry(
                                "previous_held_since",
                                Objects.requireNonNull(previous.heldSince()).toString())
                        .containsEntry(
                                "previous_lifted_at",
                                Objects.requireNonNull(previous.liftedAt()).toString()));
    }

    private List<Map<String, @Nullable Object>> holdAudits() {
        return jdbc.queryForList("""
                SELECT details::jsonb ->> 'heldSince' AS held_since,
                       (details::jsonb ->> 'marked')::integer AS marked,
                       details::jsonb #>> '{previous,heldSince}' AS previous_held_since,
                       details::jsonb #>> '{previous,liftedAt}' AS previous_lifted_at
                  FROM auth_event WHERE event_type = 'RESTORE_HOLD_RAISED'
                   AND acting_account_id = ? AND result = 'SUCCESS'
                """, adminId);
    }

    private static Map<String, @Nullable String> holdRequest(RestoreBarrierDTO barrier) {
        Map<String, @Nullable String> body = new LinkedHashMap<>();
        body.put("heldSince", Objects.requireNonNull(barrier.heldSince()).toString());
        @Nullable Instant liftedAt = barrier.liftedAt();
        body.put("liftedAt", liftedAt == null ? null : liftedAt.toString());
        return body;
    }

    private WebTestClient.ResponseSpec confirm(Instant heldSince) {
        return confirm(Map.of("heldSince", heldSince.toString()), "mock-jwt-admin-" + adminId);
    }

    private WebTestClient.ResponseSpec confirm(Map<String, ?> body, String token) {
        return webTestClient
                .post()
                .uri(URI + "/confirm")
                .headers(headers -> headers.setBearerAuth(token))
                .bodyValue(body)
                .exchange();
    }

    @Test
    void shouldRefuseConfirmationOfPendingChecksOrAnotherHold() {
        raise();
        var original = heldSince();
        live(SlackChannelJoinActions.KIND, "PENDING");
        confirm(original).expectStatus().isEqualTo(409);
        stop();
        jdbc.update("UPDATE restore_barrier SET held_since = held_since + interval '1 second'");
        confirm(original).expectStatus().isEqualTo(409);
        assertThat(get(null, 200).state()).isEqualTo(State.UP);
    }

    @Test
    void shouldRequireTheHoldTimeAndRecentSignIn() {
        raise();
        String token = "mock-jwt-admin-" + adminId;
        confirm(Map.of(), token).expectStatus().isBadRequest();
        confirm(Map.of("heldSince", "invalid"), token).expectStatus().isBadRequest();
        confirm(Map.of("heldSince", "1".repeat(1024)), token).expectStatus().isBadRequest();
        confirm(Map.of("heldSince", heldSince().toString()), "mock-jwt-stale-admin-" + adminId)
                .expectStatus()
                .isForbidden();
        assertThat(get(null, 200).state()).isEqualTo(State.UP);
    }

    @Test
    void shouldKeepTheHoldWhenTheConfirmationAuditFails() {
        raise();
        var owner = PostgreSQLTestContainer.ownerJdbc();
        owner.execute("""
                CREATE FUNCTION test_refuse_confirmation() RETURNS trigger LANGUAGE plpgsql AS $$
                BEGIN
                    RAISE EXCEPTION 'test refuses confirmation audit';
                END $$;
                CREATE TRIGGER test_refuse_confirmation BEFORE INSERT ON auth_event
                    FOR EACH ROW WHEN (NEW.acting_account_id = %d AND NEW.event_type = 'RESTORE_HOLD_CONFIRMED')
                    EXECUTE FUNCTION test_refuse_confirmation();
                """.formatted(adminId));
        try {
            confirm(heldSince()).expectStatus().isEqualTo(503);
        } finally {
            owner.execute(
                    "DROP TRIGGER test_refuse_confirmation ON auth_event; DROP FUNCTION test_refuse_confirmation();");
        }
        assertThat(get(null, 200).state()).isEqualTo(State.UP);
    }

    private WebTestClient.ResponseSpec hold(RestoreBarrierDTO barrier) {
        return hold(holdRequest(barrier), "mock-jwt-admin-" + adminId);
    }

    private WebTestClient.ResponseSpec hold(Map<String, ?> body, String token) {
        return webTestClient
                .post()
                .uri(URI + "/hold")
                .headers(headers -> headers.setBearerAuth(token))
                .bodyValue(body)
                .exchange();
    }

    @Test
    void shouldLeaveACheckUnderALiveAttemptLeasePending() {
        raise();
        UUID executing = live(SlackChannelJoinActions.KIND, "PENDING", "EXECUTING");

        assertThat(stop()).isEqualTo(new RestoreChecksStoppedDTO(0, 1));

        assertThat(outcome(executing)).isEqualTo("PENDING");
        assertThat(get(null, 200).state()).isEqualTo(State.UP);
        assertThat(audits()).hasSize(1);
    }

    @Test
    void shouldWriteNoAuditRowForAStopWithNoCheckToEnd() {
        raise();
        live(SlackChannelJoinActions.KIND, "ABSENT");

        assertThat(stop()).isEqualTo(new RestoreChecksStoppedDTO(0, 0));

        AuditedRequestCheck.acceptUnchanged(RestoreBarrierAdminController.class, "stopChecks");
        assertThat(audits()).isEmpty();
    }

    @Test
    void shouldRefuseToStopTheChecksOfABarrierThatChanged() {
        stopConflict(Instant.parse("2026-01-01T00:00:00Z"));
        raise();
        Instant read = heldSince();
        UUID pending = live(SlackChannelJoinActions.KIND, "PENDING");
        // A later restore raises the barrier again and marks the send anew.
        jdbc.update("UPDATE restore_barrier SET held_since = clock_timestamp()");
        jdbc.update("UPDATE agent_action SET restore_barrier_at = (SELECT held_since FROM restore_barrier)");

        stopConflict(read);
        assertThat(outcome(pending)).isEqualTo("PENDING");

        Instant current = heldSince();
        jdbc.update("UPDATE restore_barrier SET lifted_at = now(), lift_counts = '{}'::jsonb");

        stopConflict(current);
        assertThat(audits()).isEmpty();
    }

    /** A browser date keeps milliseconds, so the console sends back the string that it read. */
    @Test
    void shouldNameTheBarrierByTheHeldSinceStringAsRead() {
        jdbc.update("INSERT INTO restore_barrier (id, held_since) VALUES (1, '2026-12-01T10:00:00.123456Z')");
        UUID pending = live(SlackChannelJoinActions.KIND, "PENDING");
        String read = "2026-12-01T10:00:00.123456Z";
        webTestClient
                .get()
                .uri(URI)
                .headers(headers -> headers.setBearerAuth("mock-jwt-admin-" + adminId))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.heldSince")
                .isEqualTo(read);

        stopRaw("2026-12-01T10:00:00.123Z").isEqualTo(409);
        assertThat(outcome(pending)).isEqualTo("PENDING");

        stopRaw(read).isOk().expectBody().json("{\"stopped\":1,\"stillPending\":0}");
        assertThat(outcome(pending)).isEqualTo("UNPROVEN");
    }

    @Test
    void shouldEndAStoppedSlackConsentNoticeInItsChannel() {
        raise();
        jdbc.update(
                "INSERT INTO slack.channel (workspace_id, server_id, slack_team_id, slack_channel_id, consent_state,"
                        + " created_at) VALUES (?, ?, 'T-restore', 'C-restore', 'ACTIVATING', now())",
                team.getId(),
                WorkFixtures.slackServer(team.getId()));
        long request = Objects.requireNonNull(jdbc.queryForObject(
                "INSERT INTO slack.channel_consent_event (workspace_id, slack_channel_id, from_state, to_state)"
                        + " VALUES (?, 'C-restore', 'PENDING', 'ACTIVATING') RETURNING id",
                Long.class,
                team.getId()));
        UUID notice = live(
                SlackMessageAdapter.CONSENT,
                "PENDING",
                "ADMITTED",
                team.getId(),
                SlackConsentAnnouncement.idempotencyKey(team.getId(), request));

        assertThat(stop()).isEqualTo(new RestoreChecksStoppedDTO(1, 0));

        assertThat(outcome(notice)).isEqualTo("UNPROVEN");
        assertThat(jdbc.queryForObject(
                        "SELECT consent_state FROM slack.channel WHERE workspace_id = ?", String.class, team.getId()))
                .isEqualTo("FAILED");
        assertThat(jdbc.queryForList(
                        "SELECT to_state FROM slack.channel_consent_event WHERE workspace_id = ? ORDER BY id",
                        String.class,
                        team.getId()))
                .containsExactly("ACTIVATING", "FAILED");
    }

    @Test
    void shouldSayThatSomeSendsAreNoLongerListedAfterTheyWereDeleted() {
        raise();
        ended(SlackChannelJoinActions.KIND, team.getId(), "UNCERTAIN", "RESTORE_UNPROVEN", "UNPROVEN");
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
        return live(kind, outcome, state, team.getId());
    }

    private UUID live(ActionKind kind, String outcome, String state, long workspace) {
        return live(kind, outcome, state, workspace, null);
    }

    /** The trigger keeps an action's identity fixed, so a key that a test needs is written with the row. */
    private UUID live(ActionKind kind, String outcome, String state, long workspace, @Nullable String key) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                """
                INSERT INTO agent_action (id, workspace_id, kind, lane_key, idempotency_key, delivery_key, state, payload,
                  attempts, lease_epoch, leased_until, max_attempts, next_attempt_at, created_at, updated_at,
                  restore_barrier_at, restore_outcome, check_after, wanted, seen)
                SELECT ?, ?, ?, ?, ?, ?, ?, '{}'::jsonb, CASE WHEN ? = 'EXECUTING' THEN 1 ELSE 0 END,
                  CASE WHEN ? = 'EXECUTING' THEN 1 ELSE 0 END,
                  CASE WHEN ? = 'EXECUTING' THEN now() + interval '1 hour' END, 3, now(), clock_timestamp(), now(),
                  held_since, ?, CASE WHEN ? = 'PENDING' THEN now() + interval '1 day' END, 'PRESENT', 'NOTHING'
                  FROM restore_barrier
                """,
                id,
                workspace,
                kind.name(),
                "lane:" + id,
                key == null ? "key:" + id : key,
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
                  restore_outcome, wanted, seen)
                SELECT ?, ?, ?, ?, ?, ?, ?, ?, 3, now(), clock_timestamp(), now(), now(), held_since, ?, 'PRESENT',
                  CASE ? WHEN 'DONE' THEN 'PRESENT' WHEN 'UNCERTAIN' THEN 'UNKNOWN' ELSE 'NOTHING' END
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
                outcome,
                state);
        return id;
    }

    /** A personal space as its owner's sign-in creates it: its slug derives from the account. */
    private long personalSpace(long account) {
        String slug = "me--"
                + HexFormat.of()
                        .toHexDigits(account)
                        .chars()
                        .mapToObj(digit -> String.valueOf((char) ('a' + Character.digit(digit, 16))))
                        .collect(Collectors.joining());
        return Objects.requireNonNull(jdbc.queryForObject(
                "INSERT INTO workspace (slug, display_name, account_login, account_type, status, kind,"
                        + " personal_account_id) VALUES (?, 'Personal space', ?, 'USER', 'ACTIVE', 'PERSONAL', ?)"
                        + " RETURNING id",
                Long.class,
                slug,
                slug,
                account));
    }

    /** The barrier as the admin reads it before a stop. */
    private Instant heldSince() {
        return Objects.requireNonNull(get(null, 200).heldSince());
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
                .bodyValue(new StopRestoreChecksRequestDTO(heldSince()))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(RestoreChecksStoppedDTO.class)
                .returnResult()
                .getResponseBody());
    }

    /** A stop whose body holds the heldSince string as a client sends it. */
    private StatusAssertions stopRaw(String heldSince) {
        return webTestClient
                .post()
                .uri(URI + "/stop-checks")
                .headers(headers -> headers.setBearerAuth("mock-jwt-admin-" + adminId))
                .bodyValue(Map.of("heldSince", heldSince))
                .exchange()
                .expectStatus();
    }

    private void stopConflict(Instant heldSince) {
        webTestClient
                .post()
                .uri(URI + "/stop-checks")
                .headers(headers -> headers.setBearerAuth("mock-jwt-admin-" + adminId))
                .bodyValue(new StopRestoreChecksRequestDTO(heldSince))
                .exchange()
                .expectStatus()
                .isEqualTo(409);
    }
}
