package de.tum.cit.aet.hephaestus.accounts.sessions.jwt;

import de.tum.cit.aet.hephaestus.accounts.account.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.HashSet;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@ConditionalOnServerRole
@Service
public class JwtPrincipalFactory {

    /**
     * The principal for an account whose row the caller has share-locked, built from the fields
     * that lock read. {@code HephaestusJwtIssuer} is the only caller: it assembles the principal
     * after taking the lock, so a demotion or suspension that commits while an issuance waits is
     * what the token carries. Runs in the caller's transaction.
     */
    public JwtPrincipal forAuthority(Long accountId, AccountRepository.IssuanceAuthority authority) {
        if (Account.Status.valueOf(authority.getStatus()) != Account.Status.ACTIVE)
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "The account is not active.");
        var roles = new HashSet<String>();
        if (Account.AppRole.valueOf(authority.getAppRole()) == Account.AppRole.APP_ADMIN)
            roles.add(SecurityUtils.APP_ADMIN_AUTHORITY);
        if (authority.isOrganizationAdmin()) roles.add(SecurityUtils.ORGANIZATION_ADMIN_AUTHORITY);
        return new JwtPrincipal(accountId, Set.copyOf(roles));
    }
}
