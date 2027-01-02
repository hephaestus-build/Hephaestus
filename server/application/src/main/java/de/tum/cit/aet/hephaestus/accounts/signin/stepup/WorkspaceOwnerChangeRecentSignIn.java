package de.tum.cit.aet.hephaestus.accounts.signin.stepup;

import de.tum.cit.aet.hephaestus.accounts.account.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.accounts.signin.spi.WorkspaceOwnerChangeAssurance;
import de.tum.cit.aet.hephaestus.platform.audit.auth.AuthEvent;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

/** The same recent sign-in policy as an instance-admin action, recorded on {@code WORKSPACE_OWNER_CHANGE}. */
@Component
@ConditionalOnServerRole
class WorkspaceOwnerChangeRecentSignIn implements WorkspaceOwnerChangeAssurance {
    private final RecentSignInPolicy policy;

    WorkspaceOwnerChangeRecentSignIn(RecentSignInPolicy policy) {
        this.policy = policy;
    }

    @Override
    public void requireRecentSignIn(long workspaceId) {
        policy.require(
                SecurityContextHolder.getContext().getAuthentication(),
                AuthEvent.EventType.WORKSPACE_OWNER_CHANGE,
                SecurityUtils.getCurrentAccountId().orElse(null),
                workspaceId);
    }
}
