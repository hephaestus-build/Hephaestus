package de.tum.cit.aet.hephaestus.mentor.contact;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.core.EntityTagPrecondition;
import de.tum.cit.aet.hephaestus.core.auth.domain.Account;
import de.tum.cit.aet.hephaestus.core.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.core.auth.spi.AccountDirectory;
import de.tum.cit.aet.hephaestus.core.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.core.settings.InstanceSettingsService;
import de.tum.cit.aet.hephaestus.mentor.contact.ContactDecisions.Moment;
import de.tum.cit.aet.hephaestus.mentor.contact.ContactPolicy.Attention;
import de.tum.cit.aet.hephaestus.mentor.contact.ContactPolicy.Boundary;
import de.tum.cit.aet.hephaestus.mentor.contact.ContactPolicy.Decision;
import de.tum.cit.aet.hephaestus.mentor.contact.ContactPolicy.Delivery;
import de.tum.cit.aet.hephaestus.mentor.contact.ContactPolicy.Message;
import de.tum.cit.aet.hephaestus.mentor.contact.ContactPolicy.Qualification;
import de.tum.cit.aet.hephaestus.mentor.contact.ContactPolicy.Reason;
import de.tum.cit.aet.hephaestus.mentor.contact.ContactPolicy.Route;
import de.tum.cit.aet.hephaestus.mentor.contact.ContactPolicy.Transport;
import de.tum.cit.aet.hephaestus.mentor.contact.ContactPolicy.Unprompted;
import de.tum.cit.aet.hephaestus.mentor.contact.ContactPolicy.Update;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspace.WorkspaceRepository;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The contact decisions over the stored facts. The test writes a check-in as the bound owner and a notice in the effect
 * store's row shape, so each case sets exactly the state, outcome and commit time it needs. The person lives in Berlin;
 * the check-in is due on Monday 2026-12-07 at 09:00 there.
 */
class ContactDecisionsIntegrationTest extends BaseIntegrationTest {
    private static final Instant DUE = Instant.parse("2026-12-07T08:00:00Z");
    /** 23:00 in Berlin, inside the default quiet hours. */
    private static final Instant NIGHT = Instant.parse("2026-12-07T22:00:00Z");

    /** 12:00 in Berlin, outside quiet hours. */
    private static final Instant NOON = Instant.parse("2026-12-07T11:00:00Z");

    private static final Attention UNSEEN = new Attention(false, null);
    private static final Unprompted NEW_PROBLEM =
            new Unprompted(Update.NEW_ADMITTED_PROBLEM, Qualification.CURRENT, false, false, null, null);

    private final JdbcTemplate storeOwner = PostgreSQLTestContainer.ownerJdbc();

    @Autowired
    private ContactDecisions decisions;

    @Autowired
    private AccountRepository accountRepository;

    @Autowired
    private AccountDirectory accounts;

    @Autowired
    private InstanceSettingsService settings;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private OwnerScope owners;

    @Autowired
    private PlatformTransactionManager transactions;

    /** The instance starts in the fail-safe silent mode, which would hold every notification. */
    @BeforeEach
    @AfterEach
    void releaseSilentMode() {
        setSilentMode(false);
    }

    @Test
    void shouldStaySilentWithTheReasonWhenTheCheckInWasStopped() {
        long owner = person();
        UUID stopped = checkIn(owner, "STOPPED");
        UUID paused = checkIn(owner, "PAUSED");
        UUID active = checkIn(owner, "ACTIVE");

        assertThat(as(owner, () -> dispatch(owner, stopped))).isEqualTo(silence(Reason.OUTSIDE_AGREEMENT));
        assertThat(as(owner, () -> dispatch(owner, paused)))
                .as("a paused check-in skips its occurrence until Resume")
                .isEqualTo(silence(Reason.PAUSED));
        assertThat(as(owner, () -> dispatch(owner, active)))
                .as("the app shows the occurrence; in 1.0 it has no notification of its own")
                .isEqualTo(new Decision(
                        new Message(Reason.ELIGIBLE, null), Route.APP, new Delivery(Reason.NO_TRANSPORT, null, null)));
    }

    @Test
    void shouldFindNoAgreementInACheckInOfAnotherAccount() {
        long owner = person();
        long other = person();
        UUID active = checkIn(owner, "ACTIVE");

        assertThat(as(other, () -> dispatch(other, active)))
                .as("the check-in is not the other account's")
                .isEqualTo(silence(Reason.OUTSIDE_AGREEMENT));
        assertThatThrownBy(() -> as(other, () -> dispatch(owner, active)))
                .as("a transaction that another account owns refuses the decision")
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void shouldNotifyARequestedResultAtNightOnTheClaimedSlackRoute() {
        long owner = person();

        assertThat(as(owner, () -> decisions.requestedResult(owner, at(Boundary.COMMIT, Route.SLACK_DM))))
                .isEqualTo(new Decision(
                        new Message(Reason.ELIGIBLE, null),
                        Route.SLACK_DM,
                        new Delivery(Reason.ELIGIBLE, Transport.SLACK_DM, NIGHT)));
    }

    @Test
    void shouldHoldACommittedAgreedNotificationAtNightUntilTheQuietHoursEnd() {
        long owner = person();
        UUID active = checkIn(owner, "ACTIVE");

        assertThat(as(
                        owner,
                        () -> decisions
                                .checkIn(owner, active, DUE, at(Boundary.SEND, Route.SLACK_DM))
                                .delivery()))
                .as("the slot is 09:00, outside quiet hours, so a notification still waiting at 23:00 waits for 08:00")
                .isEqualTo(new Delivery(Reason.QUIET_HOURS, Transport.SLACK_DM, Instant.parse("2026-12-08T07:00:00Z")));
    }

    @Test
    void shouldSendNoNotificationWhileTheInstanceIsInSilentMode() {
        long owner = person();
        setSilentMode(true);

        assertThat(as(owner, () -> decisions.requestedResult(owner, at(Boundary.COMMIT, Route.SLACK_DM))))
                .as("the message still comes; only its notification stops")
                .isEqualTo(new Decision(
                        new Message(Reason.ELIGIBLE, null),
                        Route.SLACK_DM,
                        new Delivery(Reason.SILENT_MODE, null, null)));
    }

    @Test
    void shouldHoldASecondUnpromptedNotificationWhileANoticeHoldsTodaysSlot() {
        long delivered = person();
        notice(delivered, Instant.parse("2026-12-07T07:30:00Z"), "DELIVERED");
        long inFlight = person();
        notice(inFlight, Instant.parse("2026-12-07T07:30:00Z"), null);
        Decision held = new Decision(
                new Message(Reason.ELIGIBLE, null), Route.SLACK_DM, new Delivery(Reason.DAILY_LIMIT, null, null));

        assertThat(as(delivered, () -> unpromptedAtNoon(delivered)))
                .as("a notice that settled as delivered today holds the one slot that Sometimes allows")
                .isEqualTo(held);
        assertThat(as(inFlight, () -> unpromptedAtNoon(inFlight)))
                .as("a notice that its transport has not settled yet counts too")
                .isEqualTo(held);
    }

    @Test
    void shouldCountANoticeCommittedAfterTheEvaluationTime() {
        long owner = person();
        // Another transaction commits its notice just after this decision's evaluation time.
        notice(owner, NOON.plusSeconds(5), null);

        assertThat(as(owner, () -> unpromptedAtNoon(owner).delivery()))
                .isEqualTo(new Delivery(Reason.DAILY_LIMIT, null, null));
    }

    @Test
    void shouldNotifyWhenTheOnlyNoticeSettledAsDeliveredOnThePreviousLocalDate() {
        long owner = person();
        // Settled as delivered at 21:01 in Berlin on Sunday: the previous local date, though less than a day ago.
        notice(owner, Instant.parse("2026-12-06T20:00:00Z"), "DELIVERED");

        assertThat(as(owner, () -> unpromptedAtNoon(owner).delivery()))
                .isEqualTo(new Delivery(Reason.ELIGIBLE, Transport.SLACK_DM, NOON));
    }

    @Test
    void shouldCountANoticeThatStillWaitsFromThePreviousLocalDate() {
        long owner = person();
        // Committed at 21:55 in Berlin on Sunday and still waiting to send: it holds today's slot until it settles.
        notice(owner, Instant.parse("2026-12-06T20:55:00Z"), null);

        assertThat(as(owner, () -> unpromptedAtNoon(owner).delivery()))
                .isEqualTo(new Delivery(Reason.DAILY_LIMIT, null, null));
    }

    @Test
    void shouldNotCountANoticeThatItsTransportRefused() {
        long owner = person();
        notice(owner, Instant.parse("2026-12-07T07:30:00Z"), "REFUSED");

        assertThat(as(owner, () -> unpromptedAtNoon(owner).delivery()))
                .isEqualTo(new Delivery(Reason.ELIGIBLE, Transport.SLACK_DM, NOON));
    }

    @Test
    void shouldCountANoticeWhoseDeliveryIsUnconfirmed() {
        long owner = person();
        notice(owner, Instant.parse("2026-12-07T07:30:00Z"), "UNCONFIRMED");

        assertThat(as(owner, () -> unpromptedAtNoon(owner).delivery()))
                .as("its delivery could not be ruled out")
                .isEqualTo(new Delivery(Reason.DAILY_LIMIT, null, null));
    }

    @Test
    void shouldCountEveryOtherNoticeThatHoldsASlotButNeverTheNoticeItSends() {
        long first = person();
        UUID only = notice(first, Instant.parse("2026-12-07T10:59:00Z"), null);
        long second = person();
        // Committed at 21:55 on Sunday and held overnight; another notice settled as delivered at 08:06 today.
        UUID held = notice(second, Instant.parse("2026-12-06T20:55:00Z"), null);
        notice(second, Instant.parse("2026-12-07T07:05:00Z"), "DELIVERED");

        assertThat(as(first, () -> sendAtNoon(first, only).delivery()))
                .as("the notice that is sent never counts against itself")
                .isEqualTo(new Delivery(Reason.ELIGIBLE, Transport.SLACK_DM, NOON));
        assertThat(as(second, () -> sendAtNoon(second, held).delivery()))
                .as("a notice that settled as delivered today holds the slot, though it was committed after this one")
                .isEqualTo(new Delivery(Reason.DAILY_LIMIT, null, null));
    }

    @Test
    void shouldRefuseASendDecisionThatNamesNoNotice() {
        long owner = person();

        assertThatThrownBy(() -> as(
                        owner,
                        () -> decisions.unprompted(
                                owner, NEW_PROBLEM, new Moment(Boundary.SEND, NOON, UNSEEN, Route.SLACK_DM), null)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void shouldRefuseTheSendOfANoticeThatNoLongerWaits() {
        long owner = person();
        notice(owner, Instant.parse("2026-12-07T07:30:00Z"), "DELIVERED");
        UUID settled = notice(owner, Instant.parse("2026-12-07T10:30:00Z"), "EXPIRED");

        assertThatThrownBy(() -> as(owner, () -> sendAtNoon(owner, UUID.randomUUID())))
                .as("a notice that was erased cannot be evaluated, so it sends nothing")
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> as(owner, () -> sendAtNoon(owner, settled)))
                .as("a settled notice has nothing left to send")
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void shouldNotCountANoticeOfAnotherAccount() {
        long owner = person();
        long other = person();
        notice(other, Instant.parse("2026-12-07T07:30:00Z"), null);

        assertThat(as(owner, () -> unpromptedAtNoon(owner).delivery()))
                .isEqualTo(new Delivery(Reason.ELIGIBLE, Transport.SLACK_DM, NOON));
        assertThatThrownBy(() -> as(owner, () -> unpromptedAtNoon(other)))
                .as("a transaction that another account owns refuses the decision")
                .isInstanceOf(IllegalStateException.class);
    }

    /** An unbound read would see no notices and open the budget, so the decision binds the account itself. */
    @Test
    void shouldCountTheNoticesWhenTheCallerLeftTheTransactionUnbound() {
        long owner = person();
        notice(owner, Instant.parse("2026-12-07T07:30:00Z"), null);

        Decision unbound = Objects.requireNonNull(
                new TransactionTemplate(transactions).execute(status -> unpromptedAtNoon(owner)));

        assertThat(unbound.delivery()).isEqualTo(new Delivery(Reason.DAILY_LIMIT, null, null));
    }

    /** At the commit of a new notice, an unprompted message keeps the Slack route that its batch was claimed on. */
    private Decision unpromptedAtNoon(long account) {
        return decisions.unprompted(
                account, NEW_PROBLEM, new Moment(Boundary.COMMIT, NOON, UNSEEN, Route.SLACK_DM), null);
    }

    /** The send of a notice that is already written. */
    private Decision sendAtNoon(long account, UUID notice) {
        return decisions.unprompted(
                account, NEW_PROBLEM, new Moment(Boundary.SEND, NOON, UNSEEN, Route.SLACK_DM), notice);
    }

    /** An unprompted notice, in the row shape of the effect store, committed at {@code createdAt}. */
    private UUID notice(long account, Instant createdAt, @Nullable String outcome) {
        UUID id = UUID.randomUUID();
        long workspace = Objects.requireNonNull(workspaces
                .saveAndFlush(WorkspaceTestFixtures.activeWorkspace("contact-" + UUID.randomUUID()))
                .getId());
        storeOwner.update(
                """
                INSERT INTO mentor_effect(id, account_id, owner_kind, workspace_id, effect_key, kind, audience_transport,
                    audience_container_id, transport, route_team_id, route_channel_id, route_source_ts,
                    route_connection_id, route_linked_account_id, route_native_asker_id, route_fingerprint,
                    scope_account_generation, scope_reader_epoch, scope_consent_epoch, scope_authority, deadline, marker,
                    outcome, outcome_provider_ref, outcome_reason, settled_at, created_at)
                VALUES (?, ?, 'PERSONAL', ?, ?, 'UNPROMPTED_NOTICE', 'SLACK', 'D1', 'SLACK', 'T1', 'D1',
                    '1700000000.000100', 7, ?, 'U1', ?, 1, 1, 1, 'SLACK', ?, ?, ?, ?, ?, ?, ?)
                """,
                id,
                account,
                workspace,
                "unprompted:" + account + ":" + UUID.randomUUID(),
                account,
                "f".repeat(64),
                Timestamp.from(createdAt.plusSeconds(3600)),
                "m".repeat(64),
                outcome,
                "DELIVERED".equals(outcome) ? "1700000000.000200" : null,
                "REFUSED".equals(outcome) ? "channel_not_found" : null,
                outcome == null ? null : Timestamp.from(createdAt.plusSeconds(60)),
                Timestamp.from(createdAt));
        return id;
    }

    private Decision dispatch(long account, UUID checkIn) {
        return decisions.checkIn(account, checkIn, DUE, new Moment(Boundary.DISPATCH, DUE, UNSEEN, null));
    }

    private static Moment at(Boundary boundary, @Nullable Route claimed) {
        return new Moment(boundary, NIGHT, UNSEEN, claimed);
    }

    private static Decision silence(Reason reason) {
        return new Decision(new Message(reason, null), Route.APP, new Delivery(Reason.NO_MESSAGE, null, null));
    }

    private UUID checkIn(long account, String state) {
        UUID id = UUID.randomUUID();
        as(account, () -> jdbc.update("""
                INSERT INTO mentor_check_in(id, account_id, request_id, goal_id, weekday, local_time, time_zone, state,
                    revision, created_at, updated_at)
                VALUES (?, ?, ?, NULL, 'MONDAY', '09:00', 'Europe/Berlin', ?, 1, now(), now())
                """, id, account, UUID.randomUUID(), state));
        return id;
    }

    private <T> T as(long account, Supplier<T> work) {
        return Objects.requireNonNull(new TransactionTemplate(transactions).execute(status -> {
            owners.ofJob(account);
            return work.get();
        }));
    }

    private long person() {
        long account = Objects.requireNonNull(
                accountRepository.save(new Account("Contact person")).getId());
        accounts.setTimeZone(account, "Europe/Berlin");
        return account;
    }

    private void setSilentMode(boolean engaged) {
        var current = settings.get();
        if (current.isSilentModeEngaged() != engaged) {
            settings.updateSilentMode(
                    engaged,
                    engaged ? "contact decision test" : null,
                    null,
                    EntityTagPrecondition.parse("\"" + current.getVersion() + "\""));
        }
    }
}
