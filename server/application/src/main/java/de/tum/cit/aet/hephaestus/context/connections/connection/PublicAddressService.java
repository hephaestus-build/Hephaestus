package de.tum.cit.aet.hephaestus.context.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.account.restore.RestoreHold;
import de.tum.cit.aet.hephaestus.accounts.account.spi.AccountIssuanceHolds;
import de.tum.cit.aet.hephaestus.accounts.sessions.web.CurrentAccount;
import de.tum.cit.aet.hephaestus.platform.audit.spi.AdminAction;
import de.tum.cit.aet.hephaestus.platform.audit.spi.AuditLog;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.ScmOrigin;
import de.tum.cit.aet.hephaestus.platform.web.EntityTagPrecondition;
import de.tum.cit.aet.hephaestus.platform.web.PublicApiUrls;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * Which public address the database belongs to, and whether provider changes are held. A confirmation and a hold lock
 * the address row. A start and a webhook check ({@link ProviderChangesAdapter#decideBy}) change it only while it has no
 * address. Thus the last admin decision stands, and neither replaces it. A decision commits with its audit event, or not at all.
 */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
class PublicAddressService implements RestoreHold {
    private final PublicAddressRepository settings;
    private final PublicApiUrls urls;
    private final AccountIssuanceHolds accounts;
    private final AuditLog audit;
    private final Clock clock;

    /** The address row, or an unknown address at revision zero. Inserts no row. */
    @Transactional(readOnly = true)
    public PublicAddress current() {
        return settings.findById(PublicAddress.SINGLETON_ID).orElseGet(PublicAddress::undecided);
    }

    ProviderChangesState stateOf(PublicAddress row) {
        return ProviderChangesState.of(row.isProviderChangesHeld(), row.getPublicAddress(), urls);
    }

    /** The configured public origin as it is stored, or as configured when it cannot be compared. */
    String configuredAddress() {
        String configured = urls.originUri("").toString();
        return ScmOrigin.of(configured).orElse(configured);
    }

    /**
     * Ties the database to the configured address and ends a hold.
     *
     * @param address the address that the admin read; another configured one refuses the confirmation
     */
    @Transactional
    public PublicAddress confirm(String address, @Nullable EntityTagPrecondition precondition) {
        if (!urls.hasOwnOrigin(address)) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "This server has another address now. Read it again, then decide.");
        }
        lockActingAdmin();
        PublicAddress row = lockRow();
        EntityTagPrecondition.requireExact(precondition, Long.toString(row.getVersion()));
        ProviderChangesState previous = stateOf(row);
        if (previous == ProviderChangesState.ALLOWED) return row;

        String configured = configuredAddress();
        String previousAddress = row.getPublicAddress();
        row.setPublicAddress(configured);
        row.setPublicAddressConfirmedAt(clock.instant().truncatedTo(ChronoUnit.MICROS));
        row.setProviderChangesHeld(false);
        PublicAddress saved = settings.saveAndFlush(row);
        record(new AdminAction.PublicAddressConfirmed(
                CurrentAccount.requireId(), configured, previousAddress, previous.name()));
        return saved;
    }

    /** Holds provider changes until the next confirmation. A repeat changes nothing and records nothing. */
    @Transactional
    public PublicAddress hold() {
        lockActingAdmin();
        PublicAddress row = lockRow();
        if (row.isProviderChangesHeld()) return row;
        ProviderChangesState previous = stateOf(row);
        row.setProviderChangesHeld(true);
        PublicAddress saved = settings.saveAndFlush(row);
        record(new AdminAction.ProviderChangesHeld(CurrentAccount.requireId(), previous.name()));
        return saved;
    }

    /**
     * Stores the configured address of a server that starts on a database without one. One statement decides, so two
     * servers that start at once store one address, and a hold stays. With a recorded webhook it stores nothing: the
     * webhook can post to another address, so the first check of one decides.
     *
     * @return whether this start stored the address
     */
    @Transactional
    public boolean storeIfMissing() {
        settings.insertUndecidedIfMissing();
        return settings.storePublicAddressIfMissingWithoutWebhooks(configuredAddress()) == 1;
    }

    @Override
    public Duty duty() {
        return Duty.PROVIDER_CHANGES;
    }

    /**
     * Holds provider changes of a restored database without an address: nothing shows which server its webhooks and
     * tokens belong to, and the first start of the normal server would otherwise tie it to its own address.
     */
    @Override
    @Transactional
    public void holdAfterRestore(Instant restorePoint) {
        settings.insertUndecidedIfMissing();
        settings.holdProviderChangesIfAddressMissing();
    }

    private PublicAddress lockRow() {
        settings.insertUndecidedIfMissing();
        return settings.lockById(PublicAddress.SINGLETON_ID).orElseThrow();
    }

    /**
     * Share-locks the acting admin's account before the address row and refuses a change by an inactive account.
     */
    private void lockActingAdmin() {
        if (!accounts.holdActiveAccount(CurrentAccount.requireId())) {
            throw new AccessDeniedException("The acting account is no longer active");
        }
    }

    private void record(AdminAction action) {
        if (!audit.adminAction(action)) {
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE, "The audit trail is unavailable. Try again in a moment.");
        }
    }
}
