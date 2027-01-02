package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.accounts.account.access.RequireOrganizationAdmin;
import de.tum.cit.aet.hephaestus.accounts.account.spi.AccountIssuanceHolds;
import de.tum.cit.aet.hephaestus.accounts.signin.access.RequiresRecentSignIn;
import de.tum.cit.aet.hephaestus.platform.audit.spi.AdminAction;
import de.tum.cit.aet.hephaestus.platform.audit.spi.AuditLog;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Turns Reviews on or off for an organization. A workspace keeps its own switches. */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@WorkspaceAgnostic("The switch of Reviews covers every workspace of one organization")
public class ReviewsOrganizationService {
    private final ReviewSwitchRepository switches;
    private final AccountIssuanceHolds accounts;
    private final AuditLog audit;

    @Transactional(readOnly = true)
    public boolean enabled() {
        return switches.read().enabled();
    }

    /** Hephaestus acts again in every workspace, so a stale session cannot do it. */
    @Transactional
    @RequireOrganizationAdmin
    @RequiresRecentSignIn(refusal = "REVIEWS_CHANGED")
    public void turnOn(long actor) {
        change(actor, true);
    }

    /** No Review starts after this change, and each one that runs ends. */
    @Transactional
    public void turnOff(long actor) {
        change(actor, false);
    }

    /** The account of the admin comes first, the order in which an erasure takes its locks. */
    private void change(long actor, boolean enabled) {
        if (!accounts.holdActiveAccount(actor))
            throw new AccessDeniedException("The acting account is no longer active");
        switches.lock();
        if (switches.read().enabled() == enabled) return;
        switches.changeOrganization(enabled);
        // A change that cannot be audited does not commit.
        if (!audit.adminAction(new AdminAction.ReviewsChanged(actor, enabled)))
            throw new IllegalStateException("The audit event of a switch could not be recorded");
    }
}
