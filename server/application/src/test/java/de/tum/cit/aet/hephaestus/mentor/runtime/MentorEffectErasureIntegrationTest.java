package de.tum.cit.aet.hephaestus.mentor.runtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.mentor.adapter.MentorPersonDataCatalog;
import de.tum.cit.aet.hephaestus.mentor.spi.Binding;
import de.tum.cit.aet.hephaestus.mentor.spi.EffectOutcome;
import de.tum.cit.aet.hephaestus.mentor.spi.EffectRef;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorEffectProof;
import de.tum.cit.aet.hephaestus.mentor.spi.RetractOutcome;
import de.tum.cit.aet.hephaestus.mentor.spi.RetractRef;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * B40, the erasure part: before a person's store steps, the mentor removes each of their Slack posts. A post that was
 * or may have been sent gets one retract, idempotently; one that never left is withdrawn in place. A team question's
 * posts get theirs under the team. The effects store then deletes each post together with its retract.
 */
class MentorEffectErasureIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private MentorEffectErasure erasure;

    @Autowired
    private MentorPersonDataCatalog catalog;

    @Autowired
    private MentorEffects effects;

    @Autowired
    private MentorEffectProof proofs;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private OwnerScope owners;

    @Autowired
    private PlatformTransactionManager transactions;

    @Autowired
    private JdbcTemplate jdbc;

    /** The table owner, which row-level security does not limit. */
    private final JdbcTemplate owner = PostgreSQLTestContainer.ownerJdbc();

    private long workspace;
    private long member;

    @BeforeEach
    void setUp() {
        workspace = Objects.requireNonNull(workspaces
                .saveAndFlush(WorkspaceTestFixtures.activeWorkspace("mentor-retract-" + UUID.randomUUID()))
                .getId());
        member = Objects.requireNonNull(
                accounts.saveAndFlush(new Account("Mentor asker")).getId());
    }

    @Test
    void shouldWriteOneErasureRetractForADeliveredPostWithItsOriginalsRouteAndRequest() {
        UUID request = request("PERSONAL", null);
        UUID answer = effect("PERSONAL", null, request, "ANSWER", "SLACK", "request:" + request + ":terminal");
        settle(answer, "DELIVERED", "1700000001.000200", null);

        var pairs = erasure.retractForErasure(member);

        UUID retract = retractOf(pairs, answer);
        var row = row(retract);
        assertThat(row)
                .containsEntry("kind", "RETRACT")
                .containsEntry("retract_reason", "ERASURE")
                .containsEntry("retracts_effect_id", answer)
                .containsEntry("owner_kind", "PERSONAL")
                .containsEntry("request_id", request)
                .containsEntry("route_channel_id", "D1")
                .containsEntry("effect_key", "retract:" + answer)
                .containsEntry("outcome", null);
        assertThat(((Timestamp) Objects.requireNonNull(row.get("deadline"))).toInstant())
                .isAfter(Instant.now().plus(Duration.ofDays(7)).minusSeconds(60));
        assertThat(owner.queryForMap(
                        "SELECT id, lane_key, wanted FROM agent_action WHERE workspace_id = ? AND idempotency_key = ?",
                        workspace,
                        "retract:" + answer))
                .containsEntry("id", row.get("action_id"))
                .containsEntry("lane_key", "retract:" + answer)
                .containsEntry("wanted", "GONE");
    }

    /**
     * 5273-DESIGN § Mentor effects in the lock order, row 7a: a retract is a pure insert, whose foreign key takes only
     * {@code FOR KEY SHARE} on its original. A settlement that holds the original's row for an update does not stop it.
     */
    @Test
    void shouldWriteARetractWhileASettlementHoldsItsOriginal() throws Exception {
        UUID request = request("PERSONAL", null);
        UUID answer = effect("PERSONAL", null, request, "ANSWER", "SLACK", "request:" + request + ":terminal");
        settle(answer, "UNCONFIRMED", null, null);
        // The table owner's own transaction, so the update holds its row lock until the test releases it.
        var settling = new TransactionTemplate(
                new DataSourceTransactionManager(Objects.requireNonNull(owner.getDataSource())));
        var held = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var holder = CompletableFuture.runAsync(
                () -> settling.executeWithoutResult(status -> {
                    owner.update("UPDATE mentor_effect SET settled_at = now() WHERE id = ?", answer);
                    held.countDown();
                    try {
                        assertThat(release.await(30, TimeUnit.SECONDS)).isTrue();
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                    }
                }),
                Thread::startVirtualThread);
        try {
            assertThat(held.await(10, TimeUnit.SECONDS)).isTrue();

            var pairs = CompletableFuture.supplyAsync(
                            () -> erasure.retractForErasure(member), Thread::startVirtualThread)
                    .get(10, TimeUnit.SECONDS);

            retractOf(pairs, answer);
        } finally {
            release.countDown();
            holder.get(30, TimeUnit.SECONDS);
        }
    }

    @Test
    void shouldReturnTheSamePairsAndInsertNothingWhenCalledAgain() {
        UUID request = request("PERSONAL", null);
        UUID answer = effect("PERSONAL", null, request, "ANSWER", "SLACK", "request:" + request + ":terminal");
        settle(answer, "UNCONFIRMED", null, null);

        var first = erasure.retractForErasure(member);
        var second = erasure.retractForErasure(member);

        assertThat(second).isEqualTo(first);
        assertThat(count("SELECT count(*) FROM mentor_effect WHERE retracts_effect_id = ?", answer))
                .isEqualTo(1);
        assertThat(count("SELECT count(*) FROM agent_action WHERE idempotency_key = ?", "retract:" + answer))
                .isEqualTo(1);
    }

    /** A deleted question keeps a reply that is too old, so it must not stand in for the person's erasure. */
    @Test
    void shouldStillRemoveAPostThatADeletedQuestionKept() {
        UUID request = request("PERSONAL", null);
        UUID answer = effect("PERSONAL", null, request, "ANSWER", "SLACK", "request:" + request + ":terminal");
        settle(answer, "DELIVERED", "1700000001.000300", null);
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            owners.ofJob(member);
            effects.retractQuestion(member, request);
        });
        UUID kept = Objects.requireNonNull(
                owner.queryForObject("SELECT id FROM mentor_effect WHERE retracts_effect_id = ?", UUID.class, answer));
        settle(kept, "REFUSED", null, "TOO_OLD");

        UUID erasing = retractOf(erasure.retractForErasure(member), answer);

        assertThat(row(erasing)).containsEntry("retract_reason", "ERASURE").containsEntry("outcome", null);
        assertThat(erasure.of(List.of(new EffectRef(answer))))
                .containsEntry(new EffectRef(answer), new RetractOutcome(RetractOutcome.Code.PENDING, null));
    }

    @Test
    void shouldRetractANoticeWithNoRequest() {
        UUID notice = effect("PERSONAL", null, null, "RETENTION_NOTICE", "SLACK", "notice:" + member + ":7");
        settle(notice, "DELIVERED", "1700000001.000300", null);

        UUID retract = retractOf(erasure.retractForErasure(member), notice);

        assertThat(row(retract)).containsEntry("request_id", null).containsEntry("request_version", null);
    }

    /**
     * A retract is dated when it is written. One written after a restore barrier was lifted is claimable at once: its
     * action waits for no restore check, which a removal does not need, since a repeated delete is harmless.
     */
    @Test
    void shouldLetARetractWrittenAfterALiftedRestoreBarrierRun() {
        UUID request = request("PERSONAL", null);
        UUID answer = effect("PERSONAL", null, request, "ANSWER", "SLACK", "request:" + request + ":terminal");
        settle(answer, "DELIVERED", "1700000001.000800", null);

        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            jdbc.update("""
                    INSERT INTO restore_barrier (id, held_since, lifted_at, lift_counts)
                         VALUES (1, TIMESTAMPTZ '2026-01-02 00:00:00+00', TIMESTAMPTZ '2026-01-02 01:00:00+00', '{}')
                    ON CONFLICT (id) DO UPDATE SET held_since = excluded.held_since,
                         lifted_at = excluded.lifted_at, lift_counts = excluded.lift_counts
                    """);
            owners.ofJob(member);
            var _ = effects.retractPersonal(member);

            assertThat(jdbc.queryForList(
                            "SELECT restore_outcome FROM agent_action WHERE workspace_id = ? AND idempotency_key = ?",
                            String.class,
                            workspace,
                            "retract:" + answer))
                    .containsExactly((String) null);
            status.setRollbackOnly();
        });
    }

    @Test
    void shouldWithdrawAPostThatNeverLeftAndRetractOneWhoseActionRan() {
        UUID request = request("PERSONAL", null);
        UUID waiting = effect("PERSONAL", null, request, "RECEIPT", "SLACK", "request:" + request + ":receipt");
        UUID ran = effect("PERSONAL", null, request, "ANSWER", "SLACK", "request:" + request + ":terminal");
        action(waiting, "request:" + request + ":receipt", 0);
        action(ran, "request:" + request + ":terminal", 1);

        var pairs = erasure.retractForErasure(member);

        assertThat(row(waiting)).containsEntry("outcome", "REFUSED").containsEntry("outcome_reason", "WITHDRAWN");
        assertThat(pairs).extracting(RetractRef::original).doesNotContain(new EffectRef(waiting));
        retractOf(pairs, ran);
        assertThat(erasure.of(List.of(new EffectRef(waiting))))
                .containsEntry(new EffectRef(waiting), new RetractOutcome(RetractOutcome.Code.ABSENT, null));
    }

    /** A notice is never withdrawn: a re-armed notice may stand for an earlier post under the same delivery key. */
    @Test
    void shouldRetractANoticeWhoseActionNeverRanInsteadOfWithdrawingIt() {
        String key = "notice:" + member + ":7";
        UUID notice = effect("PERSONAL", null, null, "RETENTION_NOTICE", "SLACK", key);
        action(notice, key, 0);

        var pairs = erasure.retractForErasure(member);

        assertThat(row(notice)).containsEntry("outcome", null);
        assertThat(row(retractOf(pairs, notice)))
                .containsEntry("kind", "RETRACT")
                .containsEntry("request_id", null);
    }

    /** A refused or expired notice may be a replacement that stands for an earlier post under the same delivery key. */
    @Test
    void shouldRetractANoticeThatWasRefusedOrExpired() {
        String refusedKey = "notice:" + member + ":8";
        UUID refused = effect("PERSONAL", null, null, "RETENTION_NOTICE", "SLACK", refusedKey);
        settle(refused, "REFUSED", null, "READERS_UNPROVEN");
        String expiredKey = "notice:" + member + ":9";
        UUID expired = effect("PERSONAL", null, null, "RETENTION_NOTICE", "SLACK", expiredKey);
        settle(expired, "EXPIRED", null, null);

        var pairs = erasure.retractForErasure(member);

        for (UUID notice : List.of(refused, expired)) {
            assertThat(row(retractOf(pairs, notice)))
                    .containsEntry("kind", "RETRACT")
                    .containsEntry("route_channel_id", "D1")
                    .containsEntry("effect_key", "retract:" + notice);
        }
    }

    @Test
    void shouldLeaveAppPostsAndPostsThatWereNeverWritten() {
        UUID request = request("PERSONAL", null);
        UUID app = effect("PERSONAL", null, request, "ANSWER", "APP", "request:" + request + ":terminal");
        settle(app, "DELIVERED", "app-ref", null);
        UUID other = request("PERSONAL", null);
        UUID refused = effect("PERSONAL", null, other, "ANSWER", "SLACK", "request:" + other + ":terminal");
        settle(refused, "REFUSED", null, "STOPPED");

        var pairs = erasure.retractForErasure(member);

        assertThat(pairs).extracting(RetractRef::original).doesNotContain(new EffectRef(app), new EffectRef(refused));
        assertThat(count("SELECT count(*) FROM mentor_effect WHERE retracts_effect_id IN (?, ?)", app, refused))
                .isZero();
    }

    @Test
    void shouldRetractATeamQuestionsPostUnderTheTeam() {
        UUID team = team();
        UUID request = request("TEAM", team);
        UUID answer = effect("TEAM", team, request, "ANSWER", "SLACK", "request:" + request + ":terminal");
        settle(answer, "DELIVERED", "1700000001.000400", null);

        UUID retract = retractOf(erasure.retractForErasure(member), answer);

        assertThat(row(retract))
                .containsEntry("owner_kind", "TEAM")
                .containsEntry("team_id", team)
                .containsEntry("account_id", member);
    }

    /**
     * The proof binds a team retract's owner to settle it, and writes no effect of its own. A person's erasure waits only
     * for their own retracts, so a team retract, settled or not, never holds it.
     */
    @Test
    void shouldSettleATeamRetractUnderTheTeamAndWriteNoEffect() {
        UUID team = team();
        UUID request = request("TEAM", team);
        UUID answer = effect("TEAM", team, request, "ANSWER", "SLACK", "request:" + request + ":terminal");
        settle(answer, "DELIVERED", "1700000001.000600", null);
        UUID retract = retractOf(erasure.retractForErasure(member), answer);
        UUID action = (UUID) Objects.requireNonNull(row(retract).get("action_id"));
        int effectsBefore = count("SELECT count(*) FROM mentor_effect");

        new TransactionTemplate(transactions)
                .executeWithoutResult(
                        status -> proofs.settleAction(action, new EffectOutcome.Delivered("1700000001.000600")));

        assertThat(row(retract)).containsEntry("outcome", "DELIVERED");
        assertThat(count("SELECT count(*) FROM mentor_effect")).isEqualTo(effectsBefore);
        assertThat(erasure.personal(member)).isEmpty();
    }

    @Test
    void shouldEraseEachPostTogetherWithItsRetractAndRefuseToDeleteAnOriginalAlone() {
        UUID request = request("PERSONAL", null);
        UUID answer = effect("PERSONAL", null, request, "ANSWER", "SLACK", "request:" + request + ":terminal");
        settle(answer, "DELIVERED", "1700000001.000500", null);
        UUID retract = retractOf(erasure.retractForErasure(member), answer);

        assertThatThrownBy(() -> owner.update("DELETE FROM mentor_effect WHERE id = ?", answer))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("sfk_mentor_effect_original");

        PersonDataContributor store = catalog.contributors().stream()
                .filter(each -> each.store().equals("mentor_effect"))
                .findFirst()
                .orElseThrow();
        var scope = new PersonScope(member, List.of(), List.of());
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            owners.ofJob(member);
            var _ = store.erase(store.select(scope), scope);
        });
        assertThat(count("SELECT count(*) FROM mentor_effect WHERE id IN (?, ?)", answer, retract))
                .isZero();
    }

    @Test
    void shouldRefuseARetractWithoutItsOriginalAndAReasonOnAnyOtherKind() {
        UUID request = request("PERSONAL", null);
        UUID retract = effect("PERSONAL", null, request, "ANSWER", "SLACK", "retract:" + UUID.randomUUID());
        UUID answer = effect("PERSONAL", null, request, "RECEIPT", "SLACK", "request:" + request + ":receipt");

        assertThatThrownBy(() -> owner.update("UPDATE mentor_effect SET kind = 'RETRACT' WHERE id = ?", retract))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_mentor_effect_retract");
        assertThatThrownBy(
                        () -> owner.update("UPDATE mentor_effect SET retract_reason = 'ERASURE' WHERE id = ?", answer))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_mentor_effect_retract");
    }

    @Test
    void shouldKeepAnEndedNoticeThatAnErasureRetractNamesUntilTheErasureDeletesBoth() {
        var binding = new Binding(workspace, 7, "T1");
        String key = MentorEffectKeys.noticeKey(member, binding, "D1");
        UUID notice = effect("PERSONAL", null, null, "RETENTION_NOTICE", "SLACK", key);
        settle(notice, "UNCONFIRMED", null, null);
        retractOf(erasure.retractForErasure(member), notice);

        Boolean standing = new TransactionTemplate(transactions).execute(status -> {
            owners.ofJob(member);
            return effects.holdNotice(member, binding, "D1");
        });

        assertThat(standing).isTrue();
        assertThat(row(notice)).containsEntry("outcome", "UNCONFIRMED");
    }

    @Test
    void shouldGiveEachOriginalItsLocatorByIdsOnly() {
        UUID request = request("PERSONAL", null);
        UUID posted = effect("PERSONAL", null, request, "ANSWER", "SLACK", "request:" + request + ":terminal");
        settle(posted, "DELIVERED", "1700000001.000600", null);
        UUID unknown = effect("PERSONAL", null, request, "RECEIPT", "SLACK", "request:" + request + ":receipt");
        settle(unknown, "UNCONFIRMED", null, null);

        Map<EffectRef, String> locators = erasure.slackLocators(List.of(new EffectRef(posted), new EffectRef(unknown)));

        assertThat(locators)
                .containsEntry(new EffectRef(posted), "slack:T1/D1/1700000001.000600")
                .containsEntry(new EffectRef(unknown), "slack:T1/D1?after=1700000000.000100");
    }

    private UUID retractOf(List<RetractRef> pairs, UUID original) {
        return pairs.stream()
                .filter(pair -> pair.original().effectId().equals(original))
                .map(pair -> pair.retract().effectId())
                .findFirst()
                .orElseThrow(() -> new AssertionError("No retract of " + original + " in " + pairs));
    }

    private UUID team() {
        UUID team = UUID.randomUUID();
        owner.update(
                "INSERT INTO project_team(id, workspace_id, name, created_at) VALUES (?, ?, 'Team', now())",
                team,
                workspace);
        return team;
    }

    /** A question of the member: their own in Slack, or asked of a team in the app. Its posts go to Slack. */
    private UUID request(String ownerKind, @Nullable UUID team) {
        String transport = team == null ? "SLACK" : "APP";
        @Nullable UUID review = team == null ? null : MentorReviewFixture.reviewRow(owner, workspace);
        UUID source = UUID.randomUUID();
        owner.update(
                """
                INSERT INTO mentor_source(id, account_id, binding_id, workspace_id, container_id, native_message_id,
                    producer, revision, state, transport, owner_kind, team_id, review_id)
                VALUES (?, ?, ?, ?, 'D1', ?, 'MENTOR', '1700000000.000100', 'LIVE', ?, ?, ?, ?)
                """,
                source,
                member,
                team == null ? 7L : null,
                workspace,
                UUID.randomUUID().toString(),
                transport,
                ownerKind,
                team,
                review);
        UUID request = UUID.randomUUID();
        owner.update("""
                INSERT INTO mentor_request(id, account_id, source_id, version, state, audience_transport,
                    audience_container_id, scope_account_generation, scope_reader_epoch, scope_consent_epoch,
                    scope_authority, opened_at, deadline, admitted_revision, admitted_source_ref, delivery_generation,
                    owner_kind, team_id, workspace_id, review_id)
                VALUES (?, ?, ?, 1, 'OPEN', ?, 'D1', 1, 1, 1, 'PERSONAL', now(), now() + interval '1 hour',
                    '1700000000.000100', 'provider-event:1', 0, ?, ?, ?, ?)
                """, request, member, source, transport, ownerKind, team, workspace, review);
        return request;
    }

    private UUID effect(
            String ownerKind, @Nullable UUID team, @Nullable UUID request, String kind, String transport, String key) {
        UUID effect = UUID.randomUUID();
        owner.update(
                """
                INSERT INTO mentor_effect(id, account_id, owner_kind, team_id, workspace_id, request_id,
                    request_version, effect_key, kind, audience_transport, audience_container_id, transport,
                    route_team_id, route_channel_id, route_source_ts, route_connection_id, route_linked_account_id,
                    route_native_asker_id, route_fingerprint, scope_account_generation, scope_reader_epoch,
                    scope_consent_epoch, scope_authority, deadline, delivery_generation, created_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'D1', ?, 'T1', 'D1', '1700000000.000100', 7, ?, 'U1', ?, 1, 1,
                    1, 'SLACK', now() + interval '1 hour', ?, now())
                """,
                effect,
                member,
                ownerKind,
                team,
                workspace,
                request,
                request == null ? null : 1,
                key,
                kind,
                transport,
                transport,
                member,
                "f".repeat(64),
                request == null ? null : 0L);
        return effect;
    }

    private void settle(UUID effect, String outcome, @Nullable String providerRef, @Nullable String reason) {
        owner.update("""
                UPDATE mentor_effect SET outcome = ?, outcome_provider_ref = ?, outcome_reason = ?, settled_at = now()
                WHERE id = ?
                """, outcome, providerRef, reason, effect);
    }

    /** The effect's outbox action, waiting, after {@code attempts} earlier attempts. */
    private void action(UUID effect, String key, int attempts) {
        UUID action = UUID.randomUUID();
        owner.update("""
                INSERT INTO agent_action(id, workspace_id, kind, lane_key, idempotency_key, delivery_key, payload,
                    subject_account_id, state, attempts, max_attempts, next_attempt_at, created_at, updated_at, wanted, seen)
                VALUES (?, ?, 'MENTOR_EFFECT', ?, ?, 'v0:' || gen_random_uuid(), jsonb_build_object('effectId', ?::text),
                    ?, 'ADMITTED', ?, 3, now() + interval '1 hour', now(), now(), 'PRESENT', 'NOTHING')
                """, action, workspace, key, key, effect.toString(), member, attempts);
        owner.update("UPDATE mentor_effect SET action_id = ? WHERE id = ?", action, effect);
    }

    private Map<String, @Nullable Object> row(UUID effect) {
        return owner.queryForMap("SELECT * FROM mentor_effect WHERE id = ?", effect);
    }

    private int count(String sql, Object... arguments) {
        return Objects.requireNonNull(owner.queryForObject(sql, Integer.class, arguments));
    }
}
