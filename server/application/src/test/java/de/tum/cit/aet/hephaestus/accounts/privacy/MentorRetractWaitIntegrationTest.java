package de.tum.cit.aet.hephaestus.accounts.privacy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ExternalRemovals;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataContributor.ExternalDelivery;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.SlackReplyDeletion;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationService;
import de.tum.cit.aet.hephaestus.platform.metrics.CoreMetrics;
import de.tum.cit.aet.hephaestus.testconfig.ErasureFixtures;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Membership;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.sql.Timestamp;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.server.ResponseStatusException;

/**
 * B40 / #5447 C: a person's erasure waits at the {@code mentor_effect} step while the mentor removes one of the
 * person's own Slack posts, erases once every removal deleted its post or found it gone, and lists for the
 * administrator each post whose removal ended without removing it (B40-WAIT-DESIGN v2). Each test drives the real
 * erasure passes and settles or ages the retract rows between them, as the outbox would. The passes run the mentor's
 * stores and the two gates before them. One test erases {@link #throughEveryStore}, as the application does.
 */
class MentorRetractWaitIntegrationTest extends AbstractWorkspaceIntegrationTest {
    private static final String POSTED = "1700000001.000200";
    /** The threshold of {@code HephaestusPersonErasureStuck} in {@code deploy/chart/hephaestus/files/hephaestus-alerts.yml}. */
    private static final double STUCK_ALERT_SECONDS = 90_000;
    /** A pass that meets a held row gives up on it after this time. */
    private static final Duration LOCK_LIMIT = Duration.ofMillis(200);

    @Autowired
    private PersonDataService everyStore;

    @Autowired
    private ApplicationContext beans;

    @Autowired
    private PersonDataRegistry registry;

    @Autowired
    private ConversationService conversations;

    @Autowired
    private JdbcTemplate applicationJdbc;

    /** The table owner, which row-level security does not limit. */
    private final JdbcTemplate owner = PostgreSQLTestContainer.ownerJdbc();

    private PersonDataService personData;
    private Workspace workspace;
    private User memberUser;
    private long member;
    private long administrator;

    @BeforeEach
    void setUpPerson() {
        personData = mentorStores().build();
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        workspace = createWorkspace(
                "retract-wait-" + suffix,
                "Retract wait",
                "retract-wait-" + suffix,
                AccountType.ORG,
                persistUser("rw-owner-" + suffix));
        memberUser = persistUser("rw-member-" + suffix);
        member = accountId(memberUser);
        administrator =
                Objects.requireNonNull(persistInstanceAdmin("Erasing admin").getId());
    }

    @Test
    void shouldEraseAtOnceWhenTheMentorHasNoPostOfThePerson() {
        UUID request = erase();

        assertState(request, "COMPLETE", null);
        assertThat(records(request)).isEmpty();
    }

    @Test
    void shouldWaitWhileARetractIsOpenAndOnlyPostponeWhileItsActionIsLive() {
        UUID answer = deliveredAnswer();

        UUID request = erase();

        assertState(request, "ERASING", "MENTOR_RETRACT");
        UUID retract = retractOf(answer);
        assertThat(record(request, answer)).containsEntry("outcome", null).containsEntry("locator", locator());
        var since = owner.queryForObject(
                "SELECT waiting_since FROM person_data_request WHERE id = ?", Timestamp.class, request);
        assertThat(seconds(
                        "SELECT EXTRACT(EPOCH FROM next_check_at - waiting_since) FROM person_data_request"
                                + " WHERE id = ?",
                        request))
                .as("a live retract action checks again in 30 s")
                .isBetween(29.0, 31.0);

        ErasureFixtures.run(personData, request);
        ErasureFixtures.run(personData, request);

        assertState(request, "ERASING", "MENTOR_RETRACT");
        assertThat(owner.queryForObject(
                        "SELECT waiting_since FROM person_data_request WHERE id = ?", Timestamp.class, request))
                .as("a postponed check runs no pass")
                .isEqualTo(since);
        assertThat(count("SELECT count(*) FROM mentor_effect WHERE id IN (?, ?)", answer, retract))
                .isEqualTo(2);

        endAction(retract);
        ErasureFixtures.run(personData, request);

        assertState(request, "ERASING", "MENTOR_RETRACT");
        assertThat(owner.queryForObject(
                        "SELECT waiting_since FROM person_data_request WHERE id = ?", Timestamp.class, request))
                .as("a full pass keeps the wait's start, so the oldest-wait gauge names the right request")
                .isEqualTo(since);
        assertThat(seconds(
                        "SELECT EXTRACT(EPOCH FROM next_check_at - clock_timestamp()) FROM person_data_request"
                                + " WHERE id = ?",
                        request))
                .as("with no live action the wait checks again in 5 min")
                .isGreaterThan((double) Duration.ofMinutes(4).toSeconds());
    }

    @Test
    void shouldEraseOnceTheRetractDeletedThePost() {
        throughEveryStore();
        UUID answer = deliveredAnswer();
        UUID request = erase();
        UUID retract = retractOf(answer);

        settle(retract, "DELIVERED", null);
        ErasureFixtures.run(personData, request);

        assertState(request, "COMPLETE", null);
        assertThat(count("SELECT count(*) FROM mentor_effect WHERE id IN (?, ?)", answer, retract))
                .isZero();
        assertThat(records(request)).as("the record goes with the request").isEmpty();
        assertThat(count(
                        "SELECT count(*) FROM privacy_journal WHERE kind = 'SLACK_REPLIES_SETTLED'"
                                + " AND refs::text LIKE ?",
                        "%" + PersonDataExternalRemovals.digest(Objects.requireNonNull(workspace.getId()), answer)
                                + "%"))
                .as("a recovery after a restore does not ask about the deleted post again")
                .isOne();
        assertThat(count(
                        "SELECT count(*) FROM agent_action WHERE workspace_id = ? AND kind = 'SLACK_REPLY_DELETE'",
                        Objects.requireNonNull(workspace.getId())))
                .as("the mentor's retract deletes the post; no legacy reply delete runs for it")
                .isZero();
    }

    @Test
    void shouldEraseOnceTheRetractFoundThePostGone() {
        UUID answer = deliveredAnswer();
        UUID request = erase();

        settle(retractOf(answer), "REFUSED", "ABSENT");
        ErasureFixtures.run(personData, request);

        assertState(request, "COMPLETE", null);
    }

    @Test
    void shouldListAPostWhoseRemovalWasRefusedAndEraseOnlyAfterTheAdministratorResolvesIt() {
        UUID answer = deliveredAnswer();
        UUID request = erase();
        UUID retract = retractOf(answer);

        settle(retract, "REFUSED", "CANT_DELETE_MESSAGE");
        ErasureFixtures.run(personData, request);

        assertFailedListing(request);
        assertThat(record(request, answer)).containsEntry("outcome", "NOT_DELETABLE");
        assertThat(count("SELECT count(*) FROM mentor_effect WHERE id IN (?, ?)", answer, retract))
                .as("the mentor's rows stay until the administrator resolves the post")
                .isEqualTo(2);
        assertThatThrownBy(() -> personData.requestErasure(request, administrator, false, false))
                .isInstanceOf(ResponseStatusException.class);

        personData.requestErasure(request, administrator, true, false);
        assertThat(record(request, answer).get("resolved_at")).isNotNull();
        ErasureFixtures.run(personData, request);

        assertState(request, "COMPLETE", null);
        assertThat(count("SELECT count(*) FROM mentor_effect WHERE id IN (?, ?)", answer, retract))
                .isZero();
    }

    @Test
    void shouldListAPostThatNoConnectionCouldRemove() {
        UUID answer = deliveredAnswer();
        UUID request = erase();

        settle(retractOf(answer), "REFUSED", "NO_CONNECTION");
        ErasureFixtures.run(personData, request);

        assertFailedListing(request);
        assertThat(record(request, answer)).containsEntry("outcome", "NOT_CONFIGURED");
    }

    /** Every retract is held today (B7's proof), so it lists at the bound and stops the request. */
    @Test
    void shouldListARetractThatDidNotSettleWithinTheBoundAndStop() {
        UUID answer = deliveredAnswer();
        UUID request = erase();
        UUID retract = retractOf(answer);

        endAction(retract);
        ageRecord(request, answer, PersonDataReplyDeletions.LIMIT.plusMinutes(1));
        ErasureFixtures.run(personData, request);

        assertFailedListing(request);
        assertThat(record(request, answer))
                .containsEntry("outcome", "NOT_CONFIRMED_GONE")
                .containsEntry("last_code", PersonDataExternalRemovals.WAIT_BOUND);
        assertThat(row(retract))
                .as("the retract keeps running to its own deadline")
                .containsEntry("outcome", null);
    }

    @Test
    void shouldClearAListedPostWhenTheRetractDeletesItAfterTheBound() {
        UUID answer = deliveredAnswer();
        UUID request = erase();
        UUID retract = retractOf(answer);
        endAction(retract);
        ageRecord(request, answer, PersonDataReplyDeletions.LIMIT.plusMinutes(1));
        ErasureFixtures.run(personData, request);
        assertFailedListing(request);

        settle(retract, "DELIVERED", null);

        assertThat(personData.get(request).externalDeliveries())
                .as("the listing shows the late delete without writing it")
                .isEmpty();
        personData.requestErasure(request, administrator, false, false);
        assertThat(record(request, answer)).containsEntry("outcome", "DELETED").containsEntry("resolved_at", null);
        ErasureFixtures.run(personData, request);

        assertState(request, "COMPLETE", null);
    }

    @Test
    void shouldKeepListingAPostWhoseRetractFailsAfterTheBound() {
        UUID answer = deliveredAnswer();
        UUID request = erase();
        UUID retract = retractOf(answer);
        endAction(retract);
        ageRecord(request, answer, PersonDataReplyDeletions.LIMIT.plusMinutes(1));
        ErasureFixtures.run(personData, request);

        settle(retract, "REFUSED", "CANT_DELETE_MESSAGE");

        assertFailedListing(request);
        assertThatThrownBy(() -> personData.requestErasure(request, administrator, false, false))
                .isInstanceOf(ResponseStatusException.class);
        assertFailedListing(request);
    }

    /** A disconnect deletes the original, its retract and the action: the post may still be in Slack. */
    @Test
    void shouldListAPostWhoseRowsADisconnectRemovedDuringTheWait() {
        UUID answer = deliveredAnswer();
        UUID request = erase();
        UUID retract = retractOf(answer);
        UUID action = Objects.requireNonNull(
                owner.queryForObject("SELECT action_id FROM mentor_effect WHERE id = ?", UUID.class, retract));

        owner.update("DELETE FROM mentor_effect WHERE id IN (?, ?)", answer, retract);
        owner.update("DELETE FROM agent_action WHERE id = ?", action);
        ErasureFixtures.run(personData, request);

        assertFailedListing(request);
        assertThat(record(request, answer))
                .containsEntry("outcome", "NOT_CONFIRMED_GONE")
                .containsEntry("last_code", PersonDataExternalRemovals.ROW_GONE);
    }

    /** A post that was still in flight at the first pass moves from its `?after=` locator to its own: one record. */
    @Test
    void shouldFollowAnInFlightPostToItsDeleteInOneRecord() {
        UUID answer = answer();
        action(answer, "request:" + answer + ":terminal", 1);
        UUID request = erase();
        UUID retract = retractOf(answer);
        assertThat(record(request, answer).get("locator")).asString().contains("?after=");

        settle(answer, "DELIVERED", null, POSTED);
        settle(retract, "DELIVERED", null);
        ErasureFixtures.run(personData, request);

        assertState(request, "COMPLETE", null);
    }

    /**
     * F2: a deleted question's retract of the same post has a key of its own, so the erasure still writes its own retract
     * and waits on that one. Every eraser deletes the post with all its retracts in one statement.
     */
    @Test
    void shouldWaitOnItsOwnRetractWhenAQuestionDeleteRetractOfThePostExists() {
        UUID answer = deliveredAnswer();
        UUID questionDeleted = UUID.randomUUID();
        owner.update("""
                INSERT INTO mentor_effect(id, account_id, owner_kind, team_id, workspace_id, request_id,
                    request_version, effect_key, kind, audience_transport, audience_container_id, transport,
                    route_team_id, route_channel_id, route_source_ts, route_connection_id, route_linked_account_id,
                    route_native_asker_id, route_fingerprint, scope_account_generation, scope_reader_epoch,
                    scope_consent_epoch, scope_authority, deadline, delivery_generation, created_at,
                    retracts_effect_id, retract_reason)
                SELECT ?, account_id, owner_kind, team_id, workspace_id, request_id, request_version,
                    'retract:question:' || id, 'RETRACT', audience_transport, audience_container_id, transport,
                    route_team_id, route_channel_id, route_source_ts, route_connection_id, route_linked_account_id,
                    route_native_asker_id, route_fingerprint, scope_account_generation, scope_reader_epoch,
                    scope_consent_epoch, scope_authority, now() + interval '1 day', delivery_generation, now(), id,
                    'QUESTION_DELETED'
                  FROM mentor_effect WHERE id = ?
                """, questionDeleted, answer);
        settle(questionDeleted, "REFUSED", "TOO_OLD");

        UUID request = erase();

        assertState(request, "ERASING", "MENTOR_RETRACT");
        UUID retract = retractOf(answer);
        assertThat(retract).isNotEqualTo(questionDeleted);
        assertThat(record(request, answer))
                .containsEntry("action_id", row(retract).get("action_id"))
                .containsEntry("outcome", null);

        settle(retract, "DELIVERED", null);
        ErasureFixtures.run(personData, request);

        assertState(request, "COMPLETE", null);
        assertThat(count("SELECT count(*) FROM mentor_effect WHERE id IN (?, ?, ?)", answer, retract, questionDeleted))
                .isZero();
    }

    /**
     * F3a: a recovery run writes the retract and its action, and no outbox runs during it. The erasure waits with its
     * hold, keeps both, and finishes after start once the retract deleted the post.
     */
    @Test
    void shouldWaitForTheLiveRetractOfARecoveryRunAndFinishAfterStart() {
        UUID answer = deliveredAnswer();
        var preview = personData.preview(administrator, member, List.of());
        UUID request = preview.request().getId();
        personData.requestErasure(request, administrator, false, false);

        personData.runRecovery(request, new PersonDataReplyDeletions.Evidence(false, Set.of()));

        assertState(request, "ERASING", "MENTOR_RETRACT");
        UUID retract = retractOf(answer);
        UUID action = (UUID) Objects.requireNonNull(row(retract).get("action_id"));
        assertThat(count("SELECT count(*) FROM agent_action WHERE id = ? AND ended_at IS NULL", action))
                .isOne();
        assertThat(record(request, answer)).containsEntry("action_id", action).containsEntry("outcome", null);

        settle(retract, "DELIVERED", null);
        ErasureFixtures.run(personData, request);

        assertState(request, "COMPLETE", null);
        assertThat(count("SELECT count(*) FROM mentor_effect WHERE id IN (?, ?)", answer, retract))
                .isZero();
    }

    /**
     * A pass that fails for a temporary reason waits for nothing, so it ends the wait and sets the retry code. The next
     * pass reaches the gate again and waits for the retract.
     */
    @Test
    void shouldClearTheWaitOnAFailedPassAndWaitAgainOnTheNextPass() {
        UUID answer = deliveredAnswer();
        UUID request = erase();
        assertState(request, "ERASING", "MENTOR_RETRACT");
        // Without a live action the runner runs the full pass instead of only postponing it.
        endAction(retractOf(answer));
        failPass(request);

        assertState(request, "ERASING", null);
        assertThat(owner.queryForObject(
                        "SELECT failure_code FROM person_data_request WHERE id = ?", String.class, request))
                .isEqualTo("STORE_ERASURE_RETRY_PENDING");

        ErasureFixtures.run(personData, request);

        assertState(request, "ERASING", "MENTOR_RETRACT");
    }

    /**
     * A failed pass ends the wait but not its start: the next pass waits on from the first start, so the oldest-wait
     * gauge and {@code HephaestusPersonErasureStuck} fire at the deadline of the first wait, not a full bound later.
     */
    @Test
    void shouldKeepTheWaitStartAcrossAFailedPassSoTheStuckAlertFiresOnTime() {
        UUID answer = deliveredAnswer();
        UUID request = erase();
        assertState(request, "ERASING", "MENTOR_RETRACT");
        endAction(retractOf(answer));
        // The wait began just past the alert's threshold, as a wait that never ends reaches it.
        owner.update(
                "UPDATE person_data_request SET waiting_since = clock_timestamp() - make_interval(secs => ?)"
                        + " WHERE id = ?",
                STUCK_ALERT_SECONDS + 60,
                request);
        var since = owner.queryForObject(
                "SELECT waiting_since FROM person_data_request WHERE id = ?", Timestamp.class, request);

        failPass(request);

        assertState(request, "ERASING", null);
        assertThat(owner.queryForObject(
                        "SELECT waiting_since FROM person_data_request WHERE id = ?", Timestamp.class, request))
                .as("the failed pass keeps the wait's start")
                .isEqualTo(since);

        ErasureFixtures.run(personData, request);

        assertState(request, "ERASING", "MENTOR_RETRACT");
        assertThat(owner.queryForObject(
                        "SELECT waiting_since FROM person_data_request WHERE id = ?", Timestamp.class, request))
                .as("the next pass waits on from the first start")
                .isEqualTo(since);
        var meters = new SimpleMeterRegistry();
        new PersonDataErasureWaitMetrics(applicationJdbc, meters);
        assertThat(meters.get(CoreMetrics.PERSON_DATA_ERASURE_WAITING_OLDEST)
                        .gauge()
                        .value())
                .as("the stuck alert reads the first start and fires at its deadline")
                .isGreaterThan(STUCK_ALERT_SECONDS);
    }

    /** Fails one pass for a temporary reason: a query cancel (57014) as the pass records the request's removal. */
    private void failPass(UUID request) {
        try (var _ = RowTrigger.before(
                "person_data_external_removal",
                "UPDATE",
                "OLD.request_id = '" + request + "'",
                "BEGIN RAISE EXCEPTION 'temporary' USING ERRCODE = '57014'; END")) {
            ErasureFixtures.run(personData, request);
        }
    }

    /** A recovery run has no outbox: an open removal with no live action left needs the administrator. */
    @Test
    void shouldNeedTheAdministratorWhenARecoveryMeetsAnOpenRemoval() {
        UUID answer = deliveredAnswer();
        UUID request = erase();
        endAction(retractOf(answer));

        personData.runRecovery(request, new PersonDataReplyDeletions.Evidence(false, Set.of()));

        assertStoppedForTheAdministratorWithTheRemovalOpen(request, answer);
    }

    /** B4: the administrator's replayed resolution covered the copies shown then; it never resolves a mentor post. */
    @Test
    void shouldNotLetAReplayedResolutionResolveAMentorPost() {
        UUID answer = deliveredAnswer();
        UUID request = erase();
        endAction(retractOf(answer));

        personData.runRecovery(request, new PersonDataReplyDeletions.Evidence(true, Set.of()));

        assertThat(record(request, answer)).containsEntry("resolved_at", null);
        assertStoppedForTheAdministratorWithTheRemovalOpen(request, answer);
    }

    /**
     * Recovery's own earlier pass settles a refused post and stops. Then it replays the administrator's confirmation of
     * other copies. The replay resolves only the replies, so the post resolves only by its own digest.
     */
    @Test
    void shouldNotLetARecoveryResumeResolveARefusedPostWithoutItsDigest() {
        UUID answer = deliveredAnswer();
        UUID request = erase();
        settle(retractOf(answer), "REFUSED", "CANT_DELETE_MESSAGE");
        personData.runRecovery(request, new PersonDataReplyDeletions.Evidence(false, Set.of()));
        assertFailedListing(request);
        assertThat(record(request, answer))
                .containsEntry("outcome", "NOT_DELETABLE")
                .containsEntry("resolved_at", null);

        personData.requestErasureInRecovery(request, administrator, true, false);

        assertThat(record(request, answer)).containsEntry("resolved_at", null);
        personData.runRecovery(request, new PersonDataReplyDeletions.Evidence(true, Set.of()));
        assertFailedListing(request);
        assertThat(record(request, answer)).containsEntry("resolved_at", null);
        assertThat(count("SELECT count(*) FROM mentor_effect WHERE id = ?", answer))
                .as("the mentor's rows stay while the post is listed")
                .isOne();

        personData.requestErasureInRecovery(request, administrator, true, false);
        personData.runRecovery(
                request,
                new PersonDataReplyDeletions.Evidence(
                        true,
                        Set.of(PersonDataExternalRemovals.digest(Objects.requireNonNull(workspace.getId()), answer))));

        assertState(request, "COMPLETE", null);
    }

    /** The replayed fact names the post that the first erasure removed: the recovery does not ask about it again. */
    @Test
    void shouldEraseWhenTheReplayedFactNamesTheRemovedPost() {
        UUID answer = deliveredAnswer();
        UUID request = erase();
        endAction(retractOf(answer));

        personData.runRecovery(
                request,
                new PersonDataReplyDeletions.Evidence(
                        false,
                        Set.of(PersonDataExternalRemovals.digest(Objects.requireNonNull(workspace.getId()), answer))));

        assertState(request, "COMPLETE", null);
    }

    /** Row 24: a resume after a failure for another reason does not resolve a removal that is still open. */
    @Test
    void shouldNotResolveAnOpenRemovalWhenARequestThatFailedForAnotherReasonResumes() {
        UUID answer = deliveredAnswer();
        UUID request = erase();
        endAction(retractOf(answer));
        owner.update(
                "UPDATE person_data_request SET state = 'FAILED', failure_code = 'STORE_ERASURE_FAILED',"
                        + " waiting_for = NULL, waiting_since = NULL, next_check_at = NULL WHERE id = ?",
                request);

        personData.requestErasure(request, administrator, true, false);

        assertThat(record(request, answer)).containsEntry("resolved_at", null).containsEntry("outcome", null);
        ErasureFixtures.run(personData, request);
        assertState(request, "ERASING", "MENTOR_RETRACT");
    }

    /** Row 25: blocking the approving administrator neither settles the retract nor revokes the approval. */
    @Test
    void shouldWaitForTheRetractAndFinishWhenTheApprovingAdministratorIsBlocked() {
        UUID answer = deliveredAnswer();
        UUID request = erase();
        assertState(request, "ERASING", "MENTOR_RETRACT");
        UUID retract = retractOf(answer);
        endAction(retract);
        assertThat(owner.update("UPDATE account SET status = 'BLOCKED' WHERE id = ?", administrator))
                .isOne();

        ErasureFixtures.run(personData, request);

        assertState(request, "ERASING", "MENTOR_RETRACT");
        assertThat(record(request, answer)).containsEntry("resolved_at", null).containsEntry("outcome", null);
        assertThat(count("SELECT count(*) FROM mentor_effect WHERE id IN (?, ?)", answer, retract))
                .isEqualTo(2);

        settle(retract, "DELIVERED", null);
        ErasureFixtures.run(personData, request);

        assertState(request, "COMPLETE", null);
        assertThat(count("SELECT count(*) FROM mentor_effect WHERE id IN (?, ?)", answer, retract))
                .isZero();
        assertThat(records(request)).isEmpty();
    }

    /** Row 26: a person named by identities alone has no mentor posts to wait for, and the store reads nothing. */
    @Test
    void shouldReadNoRemovalForAPersonWithoutAnAccount() {
        var store = mentorEffectStore();

        assertThat(store.externalRemovals(
                        new PersonDataSelection(List.of()), new PersonScope(null, List.of(), List.of())))
                .isEmpty();
    }

    /**
     * Row 19, lock order: a writer settles the retract in an open transaction. The gate reads through the states
     * function, which takes no lock; phase 1's idempotent insert may wait for the writer within the session's lock
     * timeout. Either way the pass ends without a deadlock or a failure, and completes once the writer commits.
     */
    @Test
    void shouldNotBlockOnASettlementInProgress() throws Exception {
        personData = mentorStores().lockLimit(LOCK_LIMIT).build();
        UUID answer = deliveredAnswer();
        UUID request = erase();
        UUID retract = retractOf(answer);
        endAction(retract);
        try (var writer = Objects.requireNonNull(owner.getDataSource()).getConnection()) {
            writer.setAutoCommit(false);
            try (var update = writer.prepareStatement(
                    "UPDATE mentor_effect SET outcome = 'DELIVERED', outcome_provider_ref = '1700000009.000900',"
                            + " settled_at = now() WHERE id = ?")) {
                update.setObject(1, retract);
                update.executeUpdate();
            }
            long started = System.nanoTime();

            ErasureFixtures.run(personData, request);

            assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(20));
            assertThat(owner.queryForObject(
                            "SELECT state FROM person_data_request WHERE id = ?", String.class, request))
                    .isEqualTo("ERASING");
            writer.commit();
        }
        ErasureFixtures.run(personData, request);
        assertState(request, "COMPLETE", null);
    }

    /**
     * Row 19, lock order: a writer holds the original's row (owner, request, effect). The step's erase waits for it
     * within the session's lock timeout and defers the pass; it never deadlocks. After the writer ends, it completes.
     */
    @Test
    void shouldDeferWithoutADeadlockWhileAWriterHoldsTheOriginal() throws Exception {
        personData = mentorStores().lockLimit(LOCK_LIMIT).build();
        UUID answer = deliveredAnswer();
        UUID request = erase();
        UUID retract = retractOf(answer);
        settle(retract, "DELIVERED", null);
        try (var writer = Objects.requireNonNull(owner.getDataSource()).getConnection()) {
            writer.setAutoCommit(false);
            try (var lock = writer.prepareStatement(
                    "SELECT r.id FROM mentor_request r JOIN mentor_effect e ON e.request_id = r.id WHERE e.id = ?"
                            + " FOR UPDATE OF r, e")) {
                lock.setObject(1, answer);
                lock.executeQuery().close();
            }

            ErasureFixtures.run(personData, request);

            assertThat(owner.queryForObject(
                            "SELECT state FROM person_data_request WHERE id = ?", String.class, request))
                    .as("a lock wait defers the pass, it does not fail it")
                    .isEqualTo("ERASING");
            writer.rollback();
        }
        ErasureFixtures.run(personData, request);
        assertState(request, "COMPLETE", null);
    }

    private TestErasure mentorStores() {
        return TestErasure.of(beans)
                .only(
                        SlackReplyDeletion.STORE,
                        "conversation_entry",
                        "conversation_turn",
                        "conversation",
                        "mentor_effect",
                        "mentor_event",
                        "mentor_attempt_basis_edge",
                        "mentor_attempt_basis",
                        "mentor_attempt",
                        "mentor_request",
                        "mentor_source",
                        "mentor_owner");
    }

    /** The erasure of the application, which visits each store in its order. */
    private void throughEveryStore() {
        personData = everyStore;
    }

    private ExternalRemovals mentorEffectStore() {
        return registry.stores().stream()
                .filter(each -> each.store().equals("mentor_effect"))
                .map(ExternalRemovals.class::cast)
                .findFirst()
                .orElseThrow();
    }

    /**
     * N4: a retention notice re-armed while phase 1 runs slips past phase 1's snapshot. The trigger stands in for that
     * re-arm: it adds the notice in phase 1's own transaction, after phase 1 chose what to retract. The step prepares
     * again before it reads what it waits for, so the notice gets its retract in the same pass and the step waits on it.
     */
    @Test
    void shouldRetractANoticeThatARearmAddedAfterPhaseOneInTheSamePass() {
        UUID answer = deliveredAnswer();
        UUID notice = UUID.randomUUID();
        String rearm = "BEGIN INSERT INTO mentor_effect(id, account_id, owner_kind, team_id, workspace_id, request_id,"
                + " request_version, effect_key, kind, audience_transport, audience_container_id, transport,"
                + " route_team_id, route_channel_id, route_source_ts, route_connection_id, route_linked_account_id,"
                + " route_native_asker_id, route_fingerprint, scope_account_generation, scope_reader_epoch,"
                + " scope_consent_epoch, scope_authority, deadline, delivery_generation, created_at, outcome,"
                + " outcome_provider_ref, settled_at)"
                + " SELECT '" + notice + "', account_id, owner_kind, team_id, workspace_id, NULL, NULL,"
                + " 'notice:" + notice + "', 'RETENTION_NOTICE', audience_transport, audience_container_id, transport,"
                + " route_team_id, route_channel_id, route_source_ts, route_connection_id, route_linked_account_id,"
                + " route_native_asker_id, route_fingerprint, scope_account_generation, scope_reader_epoch,"
                + " scope_consent_epoch, scope_authority, deadline, NULL, now(),"
                + " 'DELIVERED', '1700000002.000300', now() FROM mentor_effect WHERE id = '" + answer + "';"
                + " RETURN NEW; END";
        try (var _ = RowTrigger.after("mentor_effect", "INSERT", retracting(answer), rearm)) {
            UUID request = erase();

            assertState(request, "ERASING", "MENTOR_RETRACT");
            assertThat(count(
                            "SELECT count(*) FROM mentor_effect WHERE retracts_effect_id = ? AND retract_reason = 'ERASURE'",
                            notice))
                    .as("the step's own preparation retracted the re-armed notice")
                    .isOne();
            assertThat(record(request, notice)).containsEntry("outcome", null);
        }
    }

    /** A notice that never posted still needs Slack's lookup: one past what Slack can read back stays listed. */
    @Test
    void shouldListANeverPostedNoticeWhoseLookupCannotConfirmIt() {
        UUID notice = notice("REFUSED", "SILENCED");
        UUID request = erase();
        UUID retract = retractOf(notice);

        settle(retract, "UNCONFIRMED", null);
        owner.update("UPDATE mentor_effect SET deadline = now() - interval '1 minute' WHERE id = ?", retract);
        ErasureFixtures.run(personData, request);

        assertFailedListingOf(request, noticeLocator());
        assertThat(record(request, notice)).containsEntry("outcome", "NOT_CONFIRMED_GONE");
    }

    /** A notice that never posted, whose connection is gone, is listed for the administrator, never read as gone. */
    @Test
    void shouldListANeverPostedNoticeWhoseConnectionIsGone() {
        UUID notice = notice("REFUSED", "SILENCED");
        UUID request = erase();

        settle(retractOf(notice), "REFUSED", "NO_CONNECTION");
        ErasureFixtures.run(personData, request);

        assertFailedListingOf(request, noticeLocator());
        assertThat(record(request, notice)).containsEntry("outcome", "NOT_CONFIGURED");
    }

    /** A retention notice to the member that ended with {@code outcome}; it never posted when refused. */
    private UUID notice(String outcome, @Nullable String reason) {
        UUID answer = answer();
        UUID notice = UUID.randomUUID();
        owner.update("""
                INSERT INTO mentor_effect(id, account_id, owner_kind, team_id, workspace_id, request_id,
                    request_version, effect_key, kind, audience_transport, audience_container_id, transport,
                    route_team_id, route_channel_id, route_source_ts, route_connection_id, route_linked_account_id,
                    route_native_asker_id, route_fingerprint, scope_account_generation, scope_reader_epoch,
                    scope_consent_epoch, scope_authority, deadline, delivery_generation, created_at, outcome,
                    outcome_reason, settled_at)
                SELECT ?, account_id, owner_kind, team_id, workspace_id, NULL, NULL, ?, 'RETENTION_NOTICE',
                    audience_transport, audience_container_id, transport, route_team_id, route_channel_id,
                    route_source_ts, route_connection_id, route_linked_account_id, route_native_asker_id,
                    route_fingerprint, scope_account_generation, scope_reader_epoch, scope_consent_epoch,
                    scope_authority, deadline, NULL, now(), ?, ?, now()
                  FROM mentor_effect WHERE id = ?
                """, notice, "notice:" + notice, outcome, reason, answer);
        // The answer was never sent: phase 1 withdraws it, so only the notice is retracted.
        return notice;
    }

    private String noticeLocator() {
        return "slack:T1/D1?after=1700000000.000100";
    }

    private void assertFailedListingOf(UUID request, String locator) {
        assertThat(owner.queryForMap("SELECT state, failure_code FROM person_data_request WHERE id = ?", request))
                .containsEntry("state", "FAILED")
                .containsEntry("failure_code", "EXTERNAL_COPIES_REQUIRE_REMOVAL");
        assertThat(personData.get(request).externalDeliveries())
                .contains(new ExternalDelivery(Objects.requireNonNull(workspace.getId()), locator));
    }

    /**
     * A recovery pass stops at an open removal, which may still be removed, so nothing is listed: the administrator
     * resumes without a confirmation, and the next normal pass waits for the removal.
     */
    private void assertStoppedForTheAdministratorWithTheRemovalOpen(UUID request, UUID removal) {
        assertThat(owner.queryForMap(
                        "SELECT state, failure_code, waiting_for FROM person_data_request WHERE id = ?", request))
                .containsEntry("state", "FAILED")
                .containsEntry("failure_code", "EXTERNAL_COPIES_REQUIRE_REMOVAL")
                .containsEntry("waiting_for", null);
        assertThat(record(request, removal)).containsEntry("outcome", null);
        assertThat(personData.get(request).externalDeliveries()).isEmpty();

        personData.requestErasure(request, administrator, false, false);
        ErasureFixtures.run(personData, request);

        assertState(request, "ERASING", "MENTOR_RETRACT");
    }

    /** K1 / row 20: a held retract keeps its action live; past the bound the pass still runs and lists the post. */
    @Test
    void shouldListAtTheBoundAlthoughTheRetractsActionIsStillLive() {
        UUID answer = deliveredAnswer();
        UUID request = erase();
        UUID retract = retractOf(answer);
        assertThat(owner.queryForObject(
                        "SELECT ended_at FROM agent_action WHERE id = (SELECT action_id FROM mentor_effect WHERE id = ?)",
                        Timestamp.class,
                        retract))
                .isNull();

        ageRecord(request, answer, PersonDataReplyDeletions.LIMIT.plusMinutes(1));
        ErasureFixtures.run(personData, request);

        assertFailedListing(request);
        assertThat(record(request, answer)).containsEntry("last_code", PersonDataExternalRemovals.WAIT_BOUND);
    }

    /**
     * A disconnect while an earlier store's step waits on a lock: the post is on the request from the pass's preparation
     * on, so the next pass lists it although the mentor step never ran before the rows went.
     */
    @Test
    void shouldListAPostWhoseRowsWentWhileAnEarlierStepWaited() throws Exception {
        personData = mentorStores().lockLimit(LOCK_LIMIT).build();
        UUID answer = deliveredAnswer();
        ensureMembership(workspace, memberUser, Membership.WorkspaceRole.MEMBER);
        var conversation = Objects.requireNonNull(conversations
                .findOrCreateMain(Objects.requireNonNull(workspace.getId()), member)
                .getId());
        var preview = personData.preview(administrator, member, List.of());
        UUID request = preview.request().getId();
        personData.requestErasure(request, administrator, false, false);
        ErasureFixtures.pastTheOpenWrites(owner, request);
        try (var writer = Objects.requireNonNull(owner.getDataSource()).getConnection()) {
            writer.setAutoCommit(false);
            try (var lock = writer.prepareStatement("SELECT id FROM conversation WHERE id = ? FOR UPDATE")) {
                lock.setObject(1, conversation);
                lock.executeQuery().close();
            }

            ErasureFixtures.run(personData, request);

            assertThat(record(request, answer)).as("recorded before any step").containsEntry("outcome", null);
            writer.rollback();
        }
        UUID retract = retractOf(answer);
        UUID action = Objects.requireNonNull(
                owner.queryForObject("SELECT action_id FROM mentor_effect WHERE id = ?", UUID.class, retract));
        owner.update("DELETE FROM mentor_effect WHERE id IN (?, ?)", answer, retract);
        owner.update("DELETE FROM agent_action WHERE id = ?", action);

        ErasureFixtures.run(personData, request);

        assertFailedListing(request);
        assertThat(record(request, answer)).containsEntry("last_code", PersonDataExternalRemovals.ROW_GONE);
    }

    /** Row 10: two posts, one deleted and one still open: the step waits and erases neither. */
    @Test
    void shouldWaitForEveryRetractBeforeErasingAny() {
        UUID deleted = deliveredAnswer();
        UUID open = deliveredAnswer();
        UUID request = erase();

        settle(retractOf(deleted), "DELIVERED", null);
        endAction(retractOf(open));
        ErasureFixtures.run(personData, request);

        assertState(request, "ERASING", "MENTOR_RETRACT");
        assertThat(record(request, deleted)).containsEntry("outcome", "DELETED");
        assertThat(record(request, open)).containsEntry("outcome", null);
        assertThat(count("SELECT count(*) FROM mentor_effect WHERE id IN (?, ?)", deleted, open))
                .isEqualTo(2);
    }

    /** Row 11: a post that never left is withdrawn in place: no retract, no record, no wait. */
    @Test
    void shouldEraseAnUnsentPostWithoutWaiting() {
        UUID unsent = answer();

        UUID request = erase();

        assertState(request, "COMPLETE", null);
        assertThat(count("SELECT count(*) FROM mentor_effect WHERE retracts_effect_id = ?", unsent))
                .isZero();
        assertThat(records(request)).isEmpty();
    }

    /**
     * A live retract never hides another post: one past the bound and one whose rows a disconnect deleted each end on the
     * next check, while the step keeps waiting on the live one.
     */
    @Test
    void shouldEndEveryPostThatNeedsTheGateWhileAnotherRetractIsStillLive() {
        UUID overdue = deliveredAnswer();
        UUID gone = deliveredAnswer();
        UUID live = deliveredAnswer();
        UUID request = erase();
        assertState(request, "ERASING", "MENTOR_RETRACT");
        ageRecord(request, overdue, PersonDataReplyDeletions.LIMIT.plusMinutes(1));
        UUID goneRetract = retractOf(gone);
        UUID goneAction = Objects.requireNonNull(
                owner.queryForObject("SELECT action_id FROM mentor_effect WHERE id = ?", UUID.class, goneRetract));
        owner.update("DELETE FROM mentor_effect WHERE id IN (?, ?)", gone, goneRetract);
        owner.update("DELETE FROM agent_action WHERE id = ?", goneAction);

        ErasureFixtures.run(personData, request);

        assertState(request, "ERASING", "MENTOR_RETRACT");
        assertThat(record(request, overdue)).containsEntry("last_code", PersonDataExternalRemovals.WAIT_BOUND);
        assertThat(record(request, gone)).containsEntry("last_code", PersonDataExternalRemovals.ROW_GONE);
        assertThat(record(request, live)).containsEntry("outcome", null);
    }

    /** A live retract does not rest a request that waits at the reply gate: that gate's own check decides. */
    @Test
    void shouldRunThePassWhenTheRequestWaitsAtTheReplyGate() {
        deliveredAnswer();
        UUID request = erase();
        owner.update("UPDATE person_data_request SET waiting_for = 'SLACK_REPLY_DELETION' WHERE id = ?", request);

        ErasureFixtures.run(personData, request);

        assertState(request, "ERASING", "MENTOR_RETRACT");
    }

    /**
     * A disconnect right after phase 1 commits: the trigger stands in for it, deleting the post's rows as phase 1's
     * transaction commits. The record committed with the retract, so the post is listed, never lost.
     */
    @Test
    void shouldListAPostWhoseRowsWentAsPhaseOneCommitted() {
        UUID answer = deliveredAnswer();
        String disconnect = "DECLARE a uuid; BEGIN"
                + " SELECT action_id INTO a FROM mentor_effect WHERE id = NEW.id;"
                + " DELETE FROM mentor_effect WHERE id IN (NEW.id, NEW.retracts_effect_id);"
                + " DELETE FROM agent_action WHERE id = a;"
                + " RETURN NULL; END";
        try (var _ = RowTrigger.atCommit("mentor_effect", "INSERT", retracting(answer), disconnect)) {
            UUID request = erase();

            assertThat(count("SELECT count(*) FROM mentor_effect WHERE id = ?", answer))
                    .as("the stand-in disconnect deleted the post's rows")
                    .isZero();
            assertFailedListing(request);
            assertThat(record(request, answer)).containsEntry("last_code", PersonDataExternalRemovals.ROW_GONE);
        }
    }

    /**
     * The record commits with the retract. A crash before phase 1's commit, here a deferred trigger that fails it, leaves
     * neither. The next pass writes both, and a disconnect after that lists the post.
     */
    @Test
    void shouldCommitTheRecordWithTheRetractOrNeither() {
        UUID answer = deliveredAnswer();
        var preview = personData.preview(administrator, member, List.of());
        UUID request = preview.request().getId();
        personData.requestErasure(request, administrator, false, false);
        try (var _ = RowTrigger.atCommit(
                "person_data_external_removal",
                "INSERT",
                "NEW.request_id = '" + request + "'",
                "BEGIN RAISE EXCEPTION 'crash before commit'; END")) {
            ErasureFixtures.run(personData, request);
        }

        assertThat(count("SELECT count(*) FROM mentor_effect WHERE retracts_effect_id = ?", answer))
                .as("the failed commit took the retract with the record")
                .isZero();
        assertThat(records(request)).isEmpty();
        assertThat(owner.queryForObject("SELECT state FROM person_data_request WHERE id = ?", String.class, request))
                .isEqualTo("FAILED");

        personData.requestErasure(request, administrator, false, false);
        ErasureFixtures.run(personData, request);

        assertState(request, "ERASING", "MENTOR_RETRACT");
        UUID retract = retractOf(answer);
        assertThat(record(request, answer)).containsEntry("outcome", null);
        UUID action = Objects.requireNonNull(
                owner.queryForObject("SELECT action_id FROM mentor_effect WHERE id = ?", UUID.class, retract));
        owner.update("DELETE FROM mentor_effect WHERE id IN (?, ?)", answer, retract);
        owner.update("DELETE FROM agent_action WHERE id = ?", action);

        ErasureFixtures.run(personData, request);

        assertFailedListing(request);
        assertThat(record(request, answer)).containsEntry("last_code", PersonDataExternalRemovals.ROW_GONE);
    }

    /**
     * A request stopped at another copy, here set by hand, while a retract was open. The retract fails before the
     * administrator resumes with a confirmation: the confirmation covers only the copies shown, so the post is listed.
     */
    @Test
    void shouldListAPostWhoseRemovalFailedAfterTheStopInsteadOfResolvingIt() {
        UUID answer = deliveredAnswer();
        UUID request = erase();
        owner.update(
                "UPDATE person_data_request SET state = 'FAILED', failure_code = 'EXTERNAL_COPIES_REQUIRE_REMOVAL',"
                        + " waiting_for = NULL, waiting_since = NULL, next_check_at = NULL WHERE id = ?",
                request);
        settle(retractOf(answer), "REFUSED", "CANT_DELETE_MESSAGE");

        personData.requestErasure(request, administrator, true, false);

        assertThat(record(request, answer))
                .containsEntry("outcome", "NOT_DELETABLE")
                .containsEntry("resolved_at", null);
        ErasureFixtures.run(personData, request);
        assertFailedListing(request);
    }

    private UUID erase() {
        var preview = personData.preview(administrator, member, List.of());
        UUID request = preview.request().getId();
        personData.requestErasure(request, administrator, false, false);
        ErasureFixtures.run(personData, request);
        return request;
    }

    private void assertState(UUID request, String state, @Nullable String waitingFor) {
        assertThat(owner.queryForMap("SELECT state, waiting_for FROM person_data_request WHERE id = ?", request))
                .containsEntry("state", state)
                .containsEntry("waiting_for", waitingFor);
    }

    private void assertFailedListing(UUID request) {
        assertThat(owner.queryForMap("SELECT state, failure_code FROM person_data_request WHERE id = ?", request))
                .containsEntry("state", "FAILED")
                .containsEntry("failure_code", "EXTERNAL_COPIES_REQUIRE_REMOVAL");
        assertThat(personData.get(request).externalDeliveries())
                .containsExactly(new ExternalDelivery(Objects.requireNonNull(workspace.getId()), locator()));
    }

    private String locator() {
        return "slack:T1/D1/" + POSTED;
    }

    /** A delivered Slack answer to the member's own question. */
    private UUID deliveredAnswer() {
        UUID answer = answer();
        settle(answer, "DELIVERED", null, POSTED);
        return answer;
    }

    private UUID answer() {
        UUID source = UUID.randomUUID();
        long ws = Objects.requireNonNull(workspace.getId());
        owner.update("""
                INSERT INTO mentor_source(id, account_id, binding_id, workspace_id, container_id, native_message_id,
                    producer, revision, state, transport, owner_kind, team_id)
                VALUES (?, ?, 7, ?, 'D1', ?, 'MENTOR', '1700000000.000100', 'LIVE', 'SLACK', 'PERSONAL', NULL)
                """, source, member, ws, UUID.randomUUID().toString());
        UUID request = UUID.randomUUID();
        owner.update("""
                INSERT INTO mentor_request(id, account_id, source_id, version, state, audience_transport,
                    audience_container_id, scope_account_generation, scope_reader_epoch, scope_consent_epoch,
                    scope_authority, opened_at, deadline, admitted_revision, admitted_source_ref, delivery_generation,
                    owner_kind, team_id, workspace_id)
                VALUES (?, ?, ?, 1, 'OPEN', 'SLACK', 'D1', 1, 1, 1, 'PERSONAL', now(), now() + interval '1 hour',
                    '1700000000.000100', 'provider-event:1', 0, 'PERSONAL', NULL, ?)
                """, request, member, source, ws);
        UUID effect = UUID.randomUUID();
        owner.update("""
                INSERT INTO mentor_effect(id, account_id, owner_kind, team_id, workspace_id, request_id,
                    request_version, effect_key, kind, audience_transport, audience_container_id, transport,
                    route_team_id, route_channel_id, route_source_ts, route_connection_id, route_linked_account_id,
                    route_native_asker_id, route_fingerprint, scope_account_generation, scope_reader_epoch,
                    scope_consent_epoch, scope_authority, deadline, delivery_generation, created_at)
                VALUES (?, ?, 'PERSONAL', NULL, ?, ?, 1, ?, 'ANSWER', 'SLACK', 'D1', 'SLACK', 'T1', 'D1',
                    '1700000000.000100', 7, ?, 'U1', ?, 1, 1, 1, 'SLACK', now() + interval '1 hour', 0, now())
                """, effect, member, ws, request, "request:" + request + ":terminal", member, "f".repeat(64));
        return effect;
    }

    private void settle(UUID effect, String outcome, @Nullable String reason) {
        settle(effect, outcome, reason, outcome.equals("DELIVERED") ? "1700000009.000900" : null);
    }

    /** A delivered effect names its Slack post, a refused one its reason (ck_mentor_effect_settlement). */
    private void settle(UUID effect, String outcome, @Nullable String reason, @Nullable String providerRef) {
        owner.update(
                "UPDATE mentor_effect SET outcome = ?, outcome_reason = ?, outcome_provider_ref = ?, settled_at = now()"
                        + " WHERE id = ?",
                outcome,
                reason,
                providerRef,
                effect);
        UUID action = owner.queryForObject("SELECT action_id FROM mentor_effect WHERE id = ?", UUID.class, effect);
        if (action != null)
            owner.update(
                    "UPDATE agent_action SET state = 'CANCELLED', stop_reason = 'WITHDRAWN', payload = NULL,"
                            + " ended_at = now() WHERE id = ? AND ended_at IS NULL",
                    action);
    }

    /** The insert of a retract of the effect. */
    private static String retracting(UUID effect) {
        return "NEW.kind = 'RETRACT' AND NEW.retracts_effect_id = '" + effect + "'";
    }

    /** The effect's outbox action, waiting, after {@code attempts} earlier attempts. */
    private void action(UUID effect, String key, int attempts) {
        UUID action = UUID.randomUUID();
        owner.update("""
                INSERT INTO agent_action(id, workspace_id, kind, lane_key, idempotency_key, delivery_key, payload,
                    subject_account_id, state, attempts, max_attempts, next_attempt_at, created_at, updated_at)
                VALUES (?, ?, 'MENTOR_EFFECT', ?, ?, ?, jsonb_build_object('effectId', ?::text), ?, 'ADMITTED', ?, 3,
                    now() + interval '1 hour', now(), now())
                """, action, workspace.getId(), key, key, key, effect.toString(), member, attempts);
        owner.update("UPDATE mentor_effect SET action_id = ? WHERE id = ?", action, effect);
    }

    private void endAction(UUID effect) {
        owner.update(
                "UPDATE agent_action SET state = 'CANCELLED', stop_reason = 'WITHDRAWN', payload = NULL, ended_at = now()"
                        + " WHERE id = (SELECT action_id FROM mentor_effect WHERE id = ?) AND ended_at IS NULL",
                effect);
    }

    private void ageRecord(UUID request, UUID removal, Duration age) {
        owner.update(
                "UPDATE person_data_external_removal SET enqueued_at = clock_timestamp() - make_interval(secs => ?)"
                        + " WHERE request_id = ? AND removal_id = ?",
                age.toSeconds(),
                request,
                removal);
    }

    private UUID retractOf(UUID original) {
        return Objects.requireNonNull(owner.queryForObject(
                "SELECT id FROM mentor_effect WHERE retracts_effect_id = ? AND retract_reason = 'ERASURE'",
                UUID.class,
                original));
    }

    private Map<String, @Nullable Object> record(UUID request, UUID removal) {
        return owner.queryForMap(
                "SELECT * FROM person_data_external_removal WHERE request_id = ? AND removal_id = ?", request, removal);
    }

    private List<Map<String, @Nullable Object>> records(UUID request) {
        return owner.queryForList("SELECT * FROM person_data_external_removal WHERE request_id = ?", request);
    }

    private Map<String, @Nullable Object> row(UUID effect) {
        return owner.queryForMap("SELECT * FROM mentor_effect WHERE id = ?", effect);
    }

    private int count(String sql, Object... arguments) {
        return Objects.requireNonNull(owner.queryForObject(sql, Integer.class, arguments));
    }

    private double seconds(String sql, Object... arguments) {
        return Objects.requireNonNull(owner.queryForObject(sql, Double.class, arguments));
    }
}
