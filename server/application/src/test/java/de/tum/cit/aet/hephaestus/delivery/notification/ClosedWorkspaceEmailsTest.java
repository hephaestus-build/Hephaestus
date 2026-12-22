package de.tum.cit.aet.hephaestus.delivery.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountContactQuery;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountDirectory;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountMembershipQuery;
import de.tum.cit.aet.hephaestus.connections.egress.OutboundEgressGuard;
import de.tum.cit.aet.hephaestus.delivery.notification.ClosedWorkspaceEmails.Requested;
import de.tum.cit.aet.hephaestus.delivery.notification.email.EmailDeliveryResult.Outcome;
import de.tum.cit.aet.hephaestus.delivery.notification.email.EmailMessage;
import de.tum.cit.aet.hephaestus.delivery.notification.email.EmailNotice.Prepared;
import de.tum.cit.aet.hephaestus.delivery.notification.email.EmailTestSupport;
import de.tum.cit.aet.hephaestus.delivery.notification.email.Emails;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.spi.ClosedWorkspaces;
import de.tum.cit.aet.hephaestus.workspaces.spi.ClosedWorkspaces.Undecided;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

class ClosedWorkspaceEmailsTest extends BaseUnitTest {
    private static final Instant CLOSED = Instant.parse("2026-11-10T14:05:00Z");
    private static final long OWNER = 4L;
    private static final long WORKSPACE = 7L;
    private static final String SETTINGS = EmailTestSupport.WEBAPP_URL + "/w/delivery-team/admin/settings";

    private final AccountContactQuery contacts = mock(AccountContactQuery.class);
    private final AccountDirectory accounts = mock(AccountDirectory.class);
    private final AccountMembershipQuery memberships = mock(AccountMembershipQuery.class);
    private final ClosedWorkspaces closed = mock(ClosedWorkspaces.class);
    private final Emails emails = mock(Emails.class);
    private final OutboundEgressGuard egress = mock(OutboundEgressGuard.class);

    @BeforeEach
    void oneOwnerOfAClosedOrganizationWorkspace() {
        when(memberships.workspace(WORKSPACE))
                .thenReturn(Optional.of(new AccountMembershipQuery.WorkspaceView("delivery-team", "Delivery team")));
        when(memberships.ownerAccountIds(WORKSPACE)).thenReturn(List.of(OWNER));
        when(contacts.activeVerifiedPrimaryEmail(OWNER)).thenReturn(Optional.of("owner@example.org"));
        when(accounts.timeZone(OWNER)).thenReturn(Optional.of(ZoneId.of("Europe/Berlin")));
        when(closed.undecided()).thenReturn(List.of(new Undecided(WORKSPACE, CLOSED, true)));
    }

    @Test
    void shouldTellTheOwnerWhyItClosedThatTheDataStaysAndHowToReopenIt() {
        var message = sent();

        assertThat(message.to()).isEqualTo("owner@example.org");
        assertThat(message.subject()).isEqualTo("A Hephaestus workspace that you own closed");
        assertThat(message.text())
                .contains("The workspace “Delivery team” closed on 10 November 2026 at 15:05 CET,"
                        + " because the Hephaestus app was uninstalled in GitHub.")
                .contains("keeps the workspace’s data until an owner decides.")
                .contains("install the app again on the same GitHub organization.")
                .contains("Open the workspace settings: " + SETTINGS + "\n");
        assertThat(message.html()).contains(SETTINGS).contains("install the app again");
        assertThat(message.unsubscribeUrl()).isNull();
    }

    @Test
    void shouldNotPromiseThatAPersonalAccountsWorkspaceReopens() {
        when(closed.undecided()).thenReturn(List.of(new Undecided(WORKSPACE, CLOSED, false)));

        assertThat(sent().text()).contains("This workspace cannot reopen").doesNotContain("GitHub organization");
    }

    @Test
    void shouldWithholdTheEmailWhenAnOwnerDecidedOrTheWorkspaceReopenedOrClosedAgain() {
        when(closed.undecided()).thenReturn(List.of());
        assertThat(prepare(CLOSED)).isEqualTo(Prepared.withhold(Outcome.EXPIRED));

        when(closed.undecided()).thenReturn(List.of(new Undecided(WORKSPACE, CLOSED.plusSeconds(60), true)));
        assertThat(prepare(CLOSED)).isEqualTo(Prepared.withhold(Outcome.EXPIRED));
    }

    @Test
    void shouldWithholdTheEmailOnceTheNextOneIsDue() {
        assertThat(prepare(CLOSED.plus(Duration.ofDays(30)).minusSeconds(1))).isInstanceOf(Prepared.Send.class);
        assertThat(prepare(CLOSED.plus(Duration.ofDays(30)))).isEqualTo(Prepared.withhold(Outcome.EXPIRED));
    }

    @Test
    void shouldWithholdTheEmailFromAPersonWhoNoLongerOwnsTheWorkspaceOrHasNoVerifiedAddress() {
        when(memberships.ownerAccountIds(WORKSPACE)).thenReturn(List.of());
        assertThat(prepare(CLOSED)).isEqualTo(Prepared.withhold(Outcome.NO_RECIPIENT));

        when(memberships.ownerAccountIds(WORKSPACE)).thenReturn(List.of(OWNER));
        when(contacts.activeVerifiedPrimaryEmail(OWNER)).thenReturn(Optional.empty());
        assertThat(prepare(CLOSED)).isEqualTo(Prepared.withhold(Outcome.NO_RECIPIENT));
    }

    @Test
    void shouldLeaveTheEmailDueWhileTheInstanceCannotSendIt() {
        when(contacts.lockForNotification(OWNER, true)).thenReturn(true);
        var pass = notice(CLOSED);

        pass.requestDue();
        when(emails.configured()).thenReturn(true);
        pass.requestDue();
        verify(emails, never()).enqueue(any(), any());

        when(egress.deliveryAllowed(any())).thenReturn(true);
        pass.requestDue();
        verify(emails).enqueue(pass, new Requested(WORKSPACE, CLOSED, 0, OWNER));
    }

    private EmailMessage sent() {
        return ((Prepared.Send) prepare(CLOSED)).message();
    }

    private Prepared prepare(Instant now) {
        return notice(now).prepare(new Requested(WORKSPACE, CLOSED, 0, OWNER));
    }

    private ClosedWorkspaceEmails notice(Instant now) {
        return new ClosedWorkspaceEmails(
                closed,
                contacts,
                accounts,
                memberships,
                EmailTestSupport.renderer(),
                emails,
                egress,
                new TransactionTemplate(mock(PlatformTransactionManager.class)),
                Clock.fixed(now, ZoneOffset.UTC));
    }
}
