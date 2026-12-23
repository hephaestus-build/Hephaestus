package de.tum.cit.aet.hephaestus.operations.settings;

import de.tum.cit.aet.hephaestus.accounts.auth.audit.AuthEvent;
import de.tum.cit.aet.hephaestus.accounts.auth.audit.AuthEventLogger;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountIssuanceHolds;
import de.tum.cit.aet.hephaestus.accounts.auth.web.CurrentAccount;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.ScmOrigin;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.platform.web.EntityTagPrecondition;
import de.tum.cit.aet.hephaestus.platform.web.PublicApiUrls;
import java.time.Clock;
import java.time.temporal.ChronoUnit;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Which public address the database belongs to, and whether provider changes are held. A confirmation and a hold lock
 * the settings row. A start and a webhook check ({@link ProviderChangesAdapter#decideBy}) change it only while it has no
 * address. Thus the last admin decision stands, and neither replaces it. A decision commits with its audit event, or not at all.
 */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@WorkspaceAgnostic("Singleton instance-wide settings row: no tenant dimension exists")
class PublicAddressService {
    private final InstanceSettingsRepository settings;
    private final PublicApiUrls urls;
    private final AccountIssuanceHolds accounts;
    private final AuthEventLogger audit;
    private final Clock clock;

    /** The settings row, or the fail-safe values that a first write starts from. Inserts no row. */
    @Transactional(readOnly = true)
    public InstanceSettings current() {
        return settings.findById(InstanceSettings.SINGLETON_ID).orElseGet(InstanceSettings::failSafeDefault);
    }

    ProviderChangesState stateOf(InstanceSettings row) {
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
    public InstanceSettings confirm(String address, @Nullable EntityTagPrecondition precondition) {
        if (!urls.hasOwnOrigin(address)) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "This server has another address now. Read it again, then decide.");
        }
        lockActingAdmin();
        InstanceSettings row = lockRow();
        EntityTagPrecondition.requireExact(precondition, Long.toString(row.getVersion()));
        ProviderChangesState previous = stateOf(row);
        if (previous == ProviderChangesState.ALLOWED) return row;

        String configured = configuredAddress();
        String previousAddress = row.getPublicAddress();
        row.setPublicAddress(configured);
        row.setPublicAddressConfirmedAt(clock.instant().truncatedTo(ChronoUnit.MICROS));
        row.setProviderChangesHeld(false);
        InstanceSettings saved = settings.saveAndFlush(row);
        record(
                AuthEvent.EventType.PUBLIC_ADDRESS_CONFIRMED,
                JsonMapper.shared()
                        .createObjectNode()
                        .put("address", configured)
                        .put("previousAddress", previousAddress)
                        .put("previousState", previous.name()));
        return saved;
    }

    /** Holds provider changes until the next confirmation. A repeat changes nothing and records nothing. */
    @Transactional
    public InstanceSettings hold() {
        lockActingAdmin();
        InstanceSettings row = lockRow();
        if (row.isProviderChangesHeld()) return row;
        ProviderChangesState previous = stateOf(row);
        row.setProviderChangesHeld(true);
        InstanceSettings saved = settings.saveAndFlush(row);
        record(
                AuthEvent.EventType.PROVIDER_CHANGES_HELD,
                JsonMapper.shared().createObjectNode().put("previousState", previous.name()));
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
        settings.insertFailSafeSingletonIfMissing();
        return settings.storePublicAddressIfMissingWithoutWebhooks(configuredAddress()) == 1;
    }

    /**
     * Holds provider changes of a restored database without an address: nothing shows which server its webhooks and
     * tokens belong to.
     */
    @Transactional
    public void holdIfAddressMissing() {
        settings.insertFailSafeSingletonIfMissing();
        settings.holdProviderChangesIfAddressMissing();
    }

    private InstanceSettings lockRow() {
        // A first write starts from the fail-safe row, with silent mode engaged.
        settings.insertFailSafeSingletonIfMissing();
        return settings.lockById(InstanceSettings.SINGLETON_ID).orElseThrow();
    }

    /**
     * Share-locks the acting admin's account before the settings row, the order in which an erasure takes them, and
     * refuses the change unless the account is still active.
     */
    private void lockActingAdmin() {
        if (!accounts.holdActiveAccount(CurrentAccount.requireId())) {
            throw new AccessDeniedException("The acting account is no longer active");
        }
    }

    private void record(AuthEvent.EventType type, ObjectNode details) {
        if (!audit.event(type, AuthEvent.Result.SUCCESS)
                .actingAccount(CurrentAccount.requireId())
                .details(details.toString())
                .recordNowInCurrentTransaction()) {
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE, "The audit trail is unavailable. Try again in a moment.");
        }
    }
}
