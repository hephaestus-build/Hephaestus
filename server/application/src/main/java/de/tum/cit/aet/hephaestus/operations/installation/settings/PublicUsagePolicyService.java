package de.tum.cit.aet.hephaestus.operations.installation.settings;

import de.tum.cit.aet.hephaestus.accounts.account.principal.CurrentAccount;
import de.tum.cit.aet.hephaestus.accounts.account.spi.AccountIssuanceHolds;
import de.tum.cit.aet.hephaestus.organizations.workspaces.instance.PublicUsageLink;
import de.tum.cit.aet.hephaestus.platform.audit.spi.AdminAction;
import de.tum.cit.aet.hephaestus.platform.audit.spi.AuditLog;
import de.tum.cit.aet.hephaestus.platform.tenancy.InstallationJob;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * The switch of the Statistics page: one for the installation. A change and its audit event commit together, or neither
 * does.
 */
@Service
@WorkspaceAgnostic("The installation has one Statistics page")
public class PublicUsagePolicyService implements PublicUsageLink {
    private static final Logger log = LoggerFactory.getLogger(PublicUsagePolicyService.class);

    private final PublicUsageChoiceRepository choices;
    private final AccountIssuanceHolds accounts;
    private final AuditLog audit;
    private final boolean configuredDefault;

    private volatile boolean lastKnownAllowed;

    PublicUsagePolicyService(
            PublicUsageChoiceRepository choices,
            AccountIssuanceHolds accounts,
            AuditLog audit,
            @Value("${hephaestus.public-usage.enabled:false}") boolean configuredDefault) {
        this.choices = choices;
        this.accounts = accounts;
        this.audit = audit;
        this.configuredDefault = configuredDefault;
    }

    /** Reads the switch from the database, so a change applies to the next read of the page. */
    public boolean allowed() {
        return policy().allowed();
    }

    PublicUsagePolicyDTO policy() {
        return view(choices.readPublicUsageAllowed());
    }

    private PublicUsagePolicyDTO view(@Nullable Boolean chosen) {
        return new PublicUsagePolicyDTO(chosen == null ? configuredDefault : chosen, chosen != null);
    }

    @Override
    public boolean lastKnownAllowed() {
        return lastKnownAllowed;
    }

    /** Reads the switch for {@link #lastKnownAllowed()}; each replica keeps its own copy in memory. */
    @InstallationJob("The installation has one switch for its Statistics page.")
    @Scheduled(fixedDelayString = "PT30S")
    void refreshLastKnownAllowed() {
        try {
            lastKnownAllowed = allowed();
        } catch (DataAccessException | TransactionException unavailable) {
            log.debug("Could not read whether the Statistics page is on", unavailable);
        }
    }

    /** @param allowed {@code null} returns to the configuration of the server */
    @Transactional
    public PublicUsagePolicyDTO update(@Nullable Boolean allowed) {
        lockActingAdmin();
        if (allowed == null) choices.forget();
        else choices.choose(allowed);
        // A change that cannot be audited does not commit.
        if (!audit.adminAction(new AdminAction.PublicUsageChanged(CurrentAccount.requireId(), allowed))) {
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE, "The audit trail is unavailable. Try again in a moment.");
        }
        return view(allowed);
    }

    /**
     * Share-locks the acting admin's account before the row of the choice, the order in which an erasure takes them, and
     * refuses the change unless the account is still active. A request that began before its actor's erasure then
     * writes no audit event with the erased actor's address and agent.
     */
    private void lockActingAdmin() {
        if (!accounts.holdActiveAccount(CurrentAccount.requireId())) {
            throw new AccessDeniedException("The acting account is no longer active");
        }
    }
}
