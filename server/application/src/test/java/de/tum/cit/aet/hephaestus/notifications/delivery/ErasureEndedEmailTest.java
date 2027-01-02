package de.tum.cit.aet.hephaestus.notifications.delivery;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.account.spi.AccountContactQuery;
import de.tum.cit.aet.hephaestus.context.actions.egress.OutboundEgressGuard;
import de.tum.cit.aet.hephaestus.notifications.delivery.email.EmailMessage;
import de.tum.cit.aet.hephaestus.notifications.delivery.email.EmailNotice.Prepared;
import de.tum.cit.aet.hephaestus.notifications.delivery.email.EmailOutcome;
import de.tum.cit.aet.hephaestus.notifications.delivery.email.EmailTestSupport;
import de.tum.cit.aet.hephaestus.notifications.delivery.email.Emails;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ErasureNotice.Ended;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ErasureEndedEmailTest extends BaseUnitTest {
    private static final Instant ENDED = Instant.parse("2027-01-02T14:05:00Z");
    private static final UUID REQUEST = UUID.fromString("3b0c0a52-6a5d-4c56-9d0e-0a6f4f6f2f0e");
    private static final String UNCONFIRMED =
            "An instance admin couldn’t confirm the removal of every posted comment or message.";

    private final AccountContactQuery contacts = mock(AccountContactQuery.class);
    private final Emails emails = mock(Emails.class);
    private final OutboundEgressGuard egress = mock(OutboundEgressGuard.class);

    @Test
    void shouldSayWhatEndedWhenAndWhereToReadWhatStays() {
        var message = sent(false);

        assertThat(message.to()).isEqualTo("person@example.org");
        assertThat(message.subject()).isEqualTo("Hephaestus has finished erasing your data");
        assertThat(message.text())
                .contains("finished erasing your data on " + EmailTestSupport.WEBAPP_URL
                        + " on 2 January 2027 at 14:05 UTC.")
                .contains("Request reference " + REQUEST)
                .contains("https://docs.hephaestus.build/user/privacy#what-stays-after-erasure\n")
                .doesNotContain(UNCONFIRMED);
        assertThat(message.html())
                .contains("2 January 2027 at 14:05 UTC")
                .contains(REQUEST.toString())
                .contains("https://docs.hephaestus.build/user/privacy#what-stays-after-erasure")
                .doesNotContain(UNCONFIRMED);
        assertThat(message.unsubscribeUrl()).isNull();
    }

    @Test
    void shouldNameTheCopiesThatAnAdministratorDidNotConfirmAsRemoved() {
        var message = sent(true);

        assertThat(message.text()).contains(UNCONFIRMED);
        assertThat(message.html()).contains(UNCONFIRMED);
    }

    @Test
    void shouldLinkToASectionThatThePrivacyPageHas() throws Exception {
        String section = ErasureEndedEmail.WHAT_STAYS.split("#", 2)[1].replace('-', ' ');

        assertThat(Files.readString(Path.of("../../docs/user/privacy.mdx")).lines())
                .anyMatch(line -> line.matches("(?i)#+ " + section + "\\?"));
    }

    @Test
    void shouldWithholdTheEmailAfterThreeDaysSoThatTheOutboxDropsTheAddress() {
        Instant late = ENDED.plus(ErasureEndedEmail.EXPIRES_AFTER);

        assertThat(notice(late.minusMillis(1)).prepare(ended(false))).isInstanceOf(Prepared.Send.class);
        assertThat(notice(late).prepare(ended(false))).isEqualTo(Prepared.withhold(EmailOutcome.EXPIRED));
        assertThat(notice(ENDED).address(ended(false)).expiresAt()).isEqualTo(late);
    }

    @Test
    void shouldKeepAnAddressOnlyWhenTheInstanceCanSendEmail() {
        when(contacts.verifiedPrimaryEmail(4L)).thenReturn(Optional.of("person@example.org"));
        var notice = notice(ENDED);

        when(egress.deliveryAllowed(any())).thenReturn(true);
        assertThat(notice.addressOf(4L)).isEmpty();

        when(emails.configured()).thenReturn(true);
        assertThat(notice.addressOf(4L)).contains("person@example.org");

        when(egress.deliveryAllowed(any())).thenReturn(false);
        assertThat(notice.addressOf(4L)).isEmpty();
    }

    private EmailMessage sent(boolean copiesUnconfirmed) {
        return ((Prepared.Send) notice(ENDED).prepare(ended(copiesUnconfirmed))).message();
    }

    private static Ended ended(boolean copiesUnconfirmed) {
        return new Ended(REQUEST, "person@example.org", ENDED, copiesUnconfirmed);
    }

    private ErasureEndedEmail notice(Instant now) {
        return new ErasureEndedEmail(
                contacts, EmailTestSupport.renderer(), emails, egress, Clock.fixed(now, ZoneOffset.UTC), "1.0.0");
    }
}
