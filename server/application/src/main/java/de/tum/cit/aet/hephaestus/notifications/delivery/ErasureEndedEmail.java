package de.tum.cit.aet.hephaestus.notifications.delivery;

import de.tum.cit.aet.hephaestus.accounts.account.spi.AccountContactQuery;
import de.tum.cit.aet.hephaestus.context.actions.egress.OutboundEgressGuard;
import de.tum.cit.aet.hephaestus.notifications.delivery.email.EmailKind;
import de.tum.cit.aet.hephaestus.notifications.delivery.email.EmailMessage;
import de.tum.cit.aet.hephaestus.notifications.delivery.email.EmailNotice;
import de.tum.cit.aet.hephaestus.notifications.delivery.email.EmailOutcome;
import de.tum.cit.aet.hephaestus.notifications.delivery.email.EmailRenderer;
import de.tum.cit.aet.hephaestus.notifications.delivery.email.Emails;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ErasureNotice;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.DocsSite;
import java.time.Clock;
import java.time.Duration;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Map;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * The last email to a person whose data is erased. The account holds no address any more, so the payload is the only
 * place that does, until the outbox clears it at the end of the action.
 */
@Component
@ConditionalOnServerRole
class ErasureEndedEmail implements ErasureNotice, EmailNotice<ErasureNotice.Ended> {
    static final Duration EXPIRES_AFTER = Duration.ofDays(3);

    static final String WHAT_STAYS = "user/privacy#what-stays-after-erasure";

    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern(
                    "d MMMM yyyy 'at' HH:mm z", EmailRenderer.LOCALE)
            .withZone(ZoneId.of("UTC"));

    private final AccountContactQuery contacts;
    private final EmailRenderer renderer;
    private final Emails emails;
    private final OutboundEgressGuard egress;
    private final Clock clock;
    private final String whatStays;

    ErasureEndedEmail(
            AccountContactQuery contacts,
            EmailRenderer renderer,
            Emails emails,
            OutboundEgressGuard egress,
            Clock clock,
            @Value("${spring.application.version}") String version) {
        this.contacts = contacts;
        this.renderer = renderer;
        this.emails = emails;
        this.egress = egress;
        this.clock = clock;
        this.whatStays = DocsSite.page(version, WHAT_STAYS);
    }

    @Override
    public Optional<String> addressOf(long accountId) {
        if (!emails.configured() || !egress.deliveryAllowed("erasure-ended-email")) return Optional.empty();
        return contacts.verifiedPrimaryEmail(accountId);
    }

    @Override
    public void erasureEnded(Ended ended) {
        emails.enqueue(this, ended);
    }

    @Override
    public EmailKind kind() {
        return EmailKind.ERASURE_ENDED;
    }

    @Override
    public Class<Ended> eventType() {
        return Ended.class;
    }

    /** It names no account: an export about the erased account would otherwise read the address again. */
    @Override
    public Address address(Ended ended) {
        return new Address(
                ended.request().toString(), null, null, ended.endedAt().plus(EXPIRES_AFTER));
    }

    @Override
    public Prepared prepare(Ended ended) {
        // The first attempt removes the action's own expiry, and a relay that stays down must not keep the address.
        if (!clock.instant().isBefore(ended.endedAt().plus(EXPIRES_AFTER))) {
            return Prepared.withhold(EmailOutcome.EXPIRED);
        }
        var rendered = renderer.render(
                EmailKind.ERASURE_ENDED,
                Map.of(
                        "endedAt",
                        WHEN.format(ended.endedAt()),
                        "reference",
                        ended.request().toString(),
                        "whatStays",
                        whatStays,
                        "copiesUnconfirmed",
                        ended.copiesUnconfirmed()));
        return Prepared.send(EmailMessage.of(EmailKind.ERASURE_ENDED, ended.address(), rendered));
    }
}
