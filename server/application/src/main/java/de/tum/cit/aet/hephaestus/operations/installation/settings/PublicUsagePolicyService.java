package de.tum.cit.aet.hephaestus.operations.installation.settings;

import de.tum.cit.aet.hephaestus.accounts.account.principal.CurrentAccount;
import de.tum.cit.aet.hephaestus.accounts.account.spi.AccountIssuanceHolds;
import de.tum.cit.aet.hephaestus.operations.installation.settings.spi.PublicUsagePolicy;
import de.tum.cit.aet.hephaestus.organizations.workspaces.instance.PublicUsageLink;
import de.tum.cit.aet.hephaestus.platform.audit.spi.AdminAction;
import de.tum.cit.aet.hephaestus.platform.audit.spi.AuditLog;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationContext;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJob;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.annotation.Transactional;

/**
 * The switch of the public usage page. A change and its audit event commit together, or neither does.
 */
@Service
@WorkspaceAgnostic("Instance publication policy applies to every workspace")
class PublicUsagePolicyService implements PublicUsagePolicy, PublicUsageLink {
    private static final Logger log = LoggerFactory.getLogger(PublicUsagePolicyService.class);

    private final PublicUsageChoiceRepository choices;
    private final AccountIssuanceHolds accounts;
    private final AuditLog audit;
    private final boolean configuredDefault;

    private final ConcurrentHashMap<OrganizationContext, Boolean> lastKnownAllowed = new ConcurrentHashMap<>();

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

    @Override
    @Transactional(readOnly = true)
    public boolean allowed() {
        return choices.findById(OrganizationContext.current().orElseThrow().id())
                .map(PublicUsageChoice::getPublicUsageAllowed)
                .orElse(configuredDefault);
    }

    @Transactional(readOnly = true)
    public PublicUsagePolicyDTO policy() {
        return view(choices.readPublicUsageAllowed());
    }

    private PublicUsagePolicyDTO view(@Nullable Boolean chosen) {
        return new PublicUsagePolicyDTO(chosen == null ? configuredDefault : chosen, chosen != null);
    }

    @Override
    public boolean lastKnownAllowed() {
        return OrganizationContext.current().map(lastKnownAllowed::get).orElse(false);
    }

    /** Reads the switch for {@link #lastKnownAllowed()}; each replica keeps its own copy in memory. */
    @OrganizationJob
    @Scheduled(fixedDelayString = "PT30S")
    void refreshLastKnownAllowed() {
        try {
            lastKnownAllowed.put(
                    OrganizationContext.current().orElseThrow(),
                    Optional.ofNullable(choices.readPublicUsageAllowed()).orElse(configuredDefault));
        } catch (DataAccessException | TransactionException unavailable) {
            log.debug("Could not read whether the Statistics page is on", unavailable);
        }
    }

    /** @param allowed {@code null} returns to the setting of the installation */
    @Transactional
    public PublicUsagePolicyDTO update(@Nullable Boolean allowed) {
        lockActingAdmin();
        choices.insertIfMissing();
        var row = choices.lockById(OrganizationContext.current().orElseThrow().id())
                .orElseThrow();
        row.setPublicUsageAllowed(allowed);
        choices.saveAndFlush(row);
        // A change that cannot be audited does not commit.
        if (!audit.adminAction(new AdminAction.PublicUsageChanged(CurrentAccount.requireId(), allowed))) {
            throw new IllegalStateException("The audit event of a public usage change could not be recorded");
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
