package de.tum.cit.aet.hephaestus.accounts.signin.oauth;

import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.signin.provider.FirstAdministratorClaims;
import de.tum.cit.aet.hephaestus.platform.audit.auth.AuthEvent;
import de.tum.cit.aet.hephaestus.platform.audit.auth.AuthEventLogger;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationContext;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
@ConditionalOnServerRole
@WorkspaceAgnostic("The first organization administrator can sign in before a workspace exists")
@RequiredArgsConstructor
class FirstAdministrator {
    private final FirstAdministratorClaims rows;
    private final AccountRepository accounts;
    private final AuthEventLogger audit;

    /** The delete and an instance admin's reassignment serialize on the same row. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void claim(long server, String subject, Account account) {
        if (OrganizationContext.current().map(OrganizationContext::first).orElse(true)
                || account.getStatus() != Account.Status.ACTIVE) return;
        int claimed = rows.claim(server, subject);
        if (claimed == 0) return;
        // JIT provisioning can return a detached account from its own transaction.
        long id = Objects.requireNonNull(account.getId());
        var local = accounts.findById(id)
                .filter(row -> row.getStatus() == Account.Status.ACTIVE)
                .orElseThrow();
        local.setOrganizationAdmin(true);
        account.setOrganizationAdmin(true);
        if (!audit.event(AuthEvent.EventType.ORGANIZATION_ROLE_CHANGED, AuthEvent.Result.SUCCESS)
                .account(id)
                .details("{\"granted\":true,\"first\":true}")
                .recordNowInCurrentTransaction()) {
            throw new IllegalStateException("Could not record the first administrator");
        }
    }
}
