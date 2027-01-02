package de.tum.cit.aet.hephaestus.mentoring.conversations.settings;

import de.tum.cit.aet.hephaestus.accounts.account.access.RequireOrganizationAdmin;
import de.tum.cit.aet.hephaestus.accounts.account.access.RequiresRecentSignIn;
import de.tum.cit.aet.hephaestus.accounts.account.spi.AccountIssuanceHolds;
import de.tum.cit.aet.hephaestus.platform.audit.spi.AdminAction;
import de.tum.cit.aet.hephaestus.platform.audit.spi.AuditLog;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Turns Mentoring on or off for an organization. A workspace keeps its own switches. */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@WorkspaceAgnostic("The switch of Mentoring covers every workspace of one organization")
public class MentoringOrganizationService {
    private final MentoringSwitchRepository switches;
    private final AccountIssuanceHolds accounts;
    private final AuditLog audit;

    @Transactional(readOnly = true)
    public boolean enabled() {
        return switches.readOrganization();
    }

    /** Hephaestus acts again in every workspace, so a stale session cannot do it. */
    @Transactional
    @RequireOrganizationAdmin
    @RequiresRecentSignIn(refusal = "MENTORING_CHANGED")
    public void turnOn(long actor) {
        change(actor, true);
    }

    /** No message leaves after this change, also none that was decided before it. */
    @Transactional
    public void turnOff(long actor) {
        change(actor, false);
    }

    /** The account of the admin comes first, the order in which an erasure takes its locks. */
    private void change(long actor, boolean enabled) {
        if (!accounts.holdActiveAccount(actor))
            throw new AccessDeniedException("The acting account is no longer active");
        switches.lock();
        if (switches.readOrganization() == enabled) return;
        switches.changeOrganization(enabled);
        // A change that cannot be audited does not commit.
        if (!audit.adminAction(new AdminAction.MentoringChanged(actor, enabled)))
            throw new IllegalStateException("The audit event of a switch could not be recorded");
    }
}
