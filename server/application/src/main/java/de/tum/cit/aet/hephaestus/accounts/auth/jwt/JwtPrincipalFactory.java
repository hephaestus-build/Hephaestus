package de.tum.cit.aet.hephaestus.accounts.auth.jwt;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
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
        return createPrincipal(
                accountId,
                Account.Status.valueOf(authority.getStatus()),
                Account.AppRole.valueOf(authority.getAppRole()));
    }

    private JwtPrincipal createPrincipal(Long accountId, Account.Status status, Account.AppRole appRole) {
        // Defense-in-depth account-status gate (ADR 0017). Every JWT-issue path funnels through
        // here.
        // A BLOCKED / DELETING / DELETED account must never be minted a principal — even if a
        // caller
        // forgot the upstream check. The OAuth success handler rejects earlier with a friendly
        // redirect;
        // this is the last line.
        if (status != Account.Status.ACTIVE) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "The account is not active.");
        }
        return new JwtPrincipal(accountId, appRole == Account.AppRole.APP_ADMIN ? Set.of("app_admin") : Set.of());
    }
}
