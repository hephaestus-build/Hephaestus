package de.tum.cit.aet.hephaestus.accounts.auth.oauth;

import de.tum.cit.aet.hephaestus.accounts.auth.audit.AuthEvent;
import de.tum.cit.aet.hephaestus.accounts.auth.audit.AuthEventLogger;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationContext;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
@ConditionalOnServerRole
@WorkspaceAgnostic("The first organization administrator can sign in before a workspace exists")
@RequiredArgsConstructor
class FirstAdministrator {
    private final JdbcClient jdbc;
    private final AccountRepository accounts;
    private final AuthEventLogger audit;

    /** The delete and an instance admin's reassignment serialize on the same row. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void claim(long server, String subject, Account account) {
        if (OrganizationContext.current().map(OrganizationContext::first).orElse(true)
                || account.getStatus() != Account.Status.ACTIVE) return;
        int claimed = jdbc.sql("""
                DELETE FROM first_admin
                 WHERE organization_id = current_organization() AND server_id = ? AND subject = ?
                """).params(server, subject).update();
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
