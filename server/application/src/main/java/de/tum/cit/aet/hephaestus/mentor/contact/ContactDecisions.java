package de.tum.cit.aet.hephaestus.mentor.contact;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountDirectory;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.connections.provider.SilentModeQuery;
import de.tum.cit.aet.hephaestus.mentor.contact.ContactPolicy.Agreed;
import de.tum.cit.aet.hephaestus.mentor.contact.ContactPolicy.Agreement;
import de.tum.cit.aet.hephaestus.mentor.contact.ContactPolicy.Attention;
import de.tum.cit.aet.hephaestus.mentor.contact.ContactPolicy.Boundary;
import de.tum.cit.aet.hephaestus.mentor.contact.ContactPolicy.Budget;
import de.tum.cit.aet.hephaestus.mentor.contact.ContactPolicy.Contact;
import de.tum.cit.aet.hephaestus.mentor.contact.ContactPolicy.Controls;
import de.tum.cit.aet.hephaestus.mentor.contact.ContactPolicy.Decision;
import de.tum.cit.aet.hephaestus.mentor.contact.ContactPolicy.Facts;
import de.tum.cit.aet.hephaestus.mentor.contact.ContactPolicy.Initiative;
import de.tum.cit.aet.hephaestus.mentor.contact.ContactPolicy.QuietHours;
import de.tum.cit.aet.hephaestus.mentor.contact.ContactPolicy.RequestedResult;
import de.tum.cit.aet.hephaestus.mentor.contact.ContactPolicy.Route;
import de.tum.cit.aet.hephaestus.mentor.contact.ContactPolicy.Routing;
import de.tum.cit.aet.hephaestus.mentor.contact.ContactPolicy.Unprompted;
import de.tum.cit.aet.hephaestus.mentor.contact.MentorNoticeRepository.Notices;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.EnumSet;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Whether the mentor may reach a person now (ADR 0139), decided over the stored facts: the person's check-in, the
 * unprompted notices that hold a slot or set the spacing, the instance's silent mode and their time zone. The caller
 * gives the {@link Moment}. Each call binds the account as its transaction's owner, so the reads see exactly the
 * account's rows: an unbound read would count no notices and, before a notice is written, open the budget. A
 * transaction that another account owns refuses the call. The binding stays on the caller's transaction after the
 * call.
 *
 * <p>A caller that writes a notice after {@link #unprompted} holds the account's {@code MentorOwner} row lock across the
 * decision and the write. Without it, two concurrent sends can both find the budget open.
 *
 * <p>Until a person's contact settings are stored, their controls are the ADR 0139 defaults: not paused, the Sometimes
 * initiative, the app as the preferred route, and quiet hours from 22:00 to 08:00. No instance or workspace setting
 * turns started messages off yet. In 1.0 the app has no notification of its own: a notification is a Slack direct
 * message, so the app route shows the message without one.
 */
@Component
@ConditionalOnServerRole
@OwnerScope.StoredOwnerOperation
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class ContactDecisions {
    private static final Budget NO_NOTICES = new Budget(0, null);

    private final MentorCheckInTermsRepository checkIns;
    private final MentorNoticeRepository notices;
    private final OwnerScope owners;
    private final AccountDirectory accounts;
    private final SilentModeQuery silentMode;

    /**
     * The facts of the moment that only the caller knows: the boundary it evaluates at, its evaluation time, what the
     * person saw, and the route it claimed. A claimed route pins the contact to it. At dispatch, an unpinned agreed or
     * unprompted contact takes the preferred route; an answer or a requested result never chooses one, so without a
     * claimed route it finds none.
     */
    public record Moment(
            Boundary boundary,
            Instant now,
            Attention attention,
            @Nullable Route claimed) {}

    /** The occurrence of a check-in that is due at {@code dueAt}. A stopped or forgotten check-in gives silence. */
    public Decision checkIn(long account, UUID checkIn, Instant dueAt, Moment moment) {
        owners.ofJob(account);
        Agreed agreed = checkIns.find(account, checkIn)
                .map(terms -> new Agreed(
                        switch (terms.state()) {
                            case ACTIVE -> Agreement.IN_SCOPE;
                            case PAUSED -> Agreement.PAUSED;
                            case STOPPED -> Agreement.OUTSIDE;
                        },
                        dueAt,
                        QuietHours.DEFAULT.endIfQuiet(dueAt.atZone(ZoneId.of(terms.timeZone()))) != null))
                .orElseGet(() -> new Agreed(Agreement.OUTSIDE, dueAt, false));
        return decide(account, agreed, moment, null);
    }

    /**
     * A result that the person asked for. It keeps the route that its request was claimed on, so a moment without a
     * claimed route finds no route.
     */
    public Decision requestedResult(long account, Moment moment) {
        owners.ofJob(account);
        return decide(account, new RequestedResult(), moment, null);
    }

    /**
     * A message that the mentor starts for a reason in code; only its notification spends the daily budget. Before the
     * notice is written, {@code notice} is null. At its send, it is the notice's effect id: the budget then counts every
     * other notice that holds a slot, never the notice itself. A send whose notice no longer waits to send is refused:
     * the rule cannot be evaluated for it, so it sends nothing (ADR 0139 rule 15).
     */
    public Decision unprompted(long account, Unprompted contact, Moment moment, @Nullable UUID notice) {
        if ((moment.boundary() == Boundary.SEND) != (notice != null)) {
            throw new IllegalArgumentException("A send decision names its notice, and only a send decision does");
        }
        owners.ofJob(account);
        return decide(account, contact, moment, notice);
    }

    private Decision decide(long account, Contact contact, Moment moment, @Nullable UUID notice) {
        ZonedDateTime local =
                moment.now().atZone(accounts.timeZone(account).orElse(AccountDirectory.DEFAULT_TIME_ZONE));
        Route claimed = moment.claimed();
        EnumSet<Route> allowed = EnumSet.of(Route.APP);
        if (claimed != null) allowed.add(claimed);
        Routing routing = new Routing(allowed, claimed, Route.APP, null);
        Controls controls = new Controls(
                true,
                true,
                false,
                false,
                silentMode.isSilentModeEngaged(),
                QuietHours.DEFAULT,
                Initiative.SOMETIMES,
                null);
        Budget budget = contact instanceof Unprompted ? budget(account, local, notice) : NO_NOTICES;
        return ContactPolicy.decide(
                new Facts(contact, moment.boundary(), local, routing, controls, moment.attention(), budget));
    }

    /**
     * The notices that hold a slot on the person's local date, and the last notice: the latest delivered or unconfirmed
     * settlement since the earlier of local midnight and the spacing window's start, or a waiting notice's creation,
     * however old.
     */
    private Budget budget(long account, ZonedDateTime local, @Nullable UUID notice) {
        Instant now = local.toInstant();
        Instant dayStart = local.toLocalDate().atStartOfDay(local.getZone()).toInstant();
        Instant spacingStart = now.minus(ContactPolicy.OFTEN_SPACING);
        Instant from = dayStart.isBefore(spacingStart) ? dayStart : spacingStart;
        Notices had = notice == null
                ? notices.before(account, dayStart, from)
                : notices.besides(account, dayStart, from, notice);
        if (notice != null && had.sending() == 0) {
            throw new IllegalStateException("The notice to send no longer waits to send");
        }
        return new Budget(Math.toIntExact(had.today()), had.last());
    }
}
