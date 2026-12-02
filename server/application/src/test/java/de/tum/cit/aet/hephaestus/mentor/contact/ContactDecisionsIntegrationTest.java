package de.tum.cit.aet.hephaestus.mentor.contact;

import static org.assertj.core.api.Assertions.assertThat;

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
import de.tum.cit.aet.hephaestus.mentor.contact.ContactPolicy.Reason;
import de.tum.cit.aet.hephaestus.mentor.contact.ContactPolicy.Route;
import de.tum.cit.aet.hephaestus.mentor.contact.ContactPolicy.Transport;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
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
 * The contact decisions over the stored facts. Nothing in production writes a check-in yet, so the test writes it as
 * the bound owner. The person lives in Berlin; the check-in is due on Monday 2026-12-07 at 09:00 there.
 */
class ContactDecisionsIntegrationTest extends BaseIntegrationTest {
    private static final Instant DUE = Instant.parse("2026-12-07T08:00:00Z");
    /** 23:00 in Berlin, inside the default quiet hours. */
    private static final Instant NIGHT = Instant.parse("2026-12-07T22:00:00Z");

    private static final Attention UNSEEN = new Attention(false, null);

    @Autowired
    private ContactDecisions decisions;

    @Autowired
    private AccountRepository accountRepository;

    @Autowired
    private AccountDirectory accounts;

    @Autowired
    private InstanceSettingsService settings;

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

        assertThat(as(other, () -> dispatch(other, active))).isEqualTo(silence(Reason.OUTSIDE_AGREEMENT));
        assertThat(as(other, () -> dispatch(owner, active)))
                .as("row-level security hides the owner's check-in from a call bound to another account")
                .isEqualTo(silence(Reason.OUTSIDE_AGREEMENT));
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
