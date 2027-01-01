package de.tum.cit.aet.hephaestus.accounts.identities.provider;

import de.tum.cit.aet.hephaestus.accounts.account.principal.CurrentAccount;
import de.tum.cit.aet.hephaestus.accounts.account.spi.AccountRoleHold;
import de.tum.cit.aet.hephaestus.accounts.identities.provider.InstallationApps.InstallationAppDTO;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.platform.audit.auth.AuthEvent;
import de.tum.cit.aet.hephaestus.platform.audit.auth.AuthEventLogger;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class InstallationAppService {
    private final InstallationApps apps;
    private final IdentityProviderLookup.Registration servers;
    private final AccountRoleHold roles;
    private final AuthEventLogger audit;

    @WorkspaceAgnostic("An app of the installation is allowed for a whole organization")
    @Transactional(readOnly = true)
    public List<InstallationAppDTO> list() {
        return apps.list();
    }

    @Transactional
    public void choose(UUID id, boolean allow) {
        long actor = CurrentAccount.requireId();
        if (!roles.holdOrganizationAdmin(actor)) {
            throw new AccessDeniedException("The acting account is no longer an organization admin");
        }
        var offer = apps.list().stream()
                .filter(app -> app.id().equals(id))
                .findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "This app is unavailable."));
        if (offer.allowed() == allow) return;
        if (allow) {
            var server =
                    servers.registerIdentityProvider(IdentityProviderType.valueOf(offer.kind()), offer.serverUrl());
            if (!apps.allow(server, id))
                throw new ResponseStatusException(
                        HttpStatus.CONFLICT,
                        "Check which app this organization allows for this server. Withdraw access before you choose another app.");
        } else if (!apps.withdraw(id)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "The app changed. Reload the page and try again.");
        }
        var operation = allow ? "allowed" : "withdrawn";
        if (!audit.event(AuthEvent.EventType.INTEGRATION_APP_CHANGED, AuthEvent.Result.SUCCESS)
                .actingAccount(actor)
                .details("{\"appId\":\"" + id + "\",\"operation\":\"" + operation + "\"}")
                .recordNowInCurrentTransaction()) {
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE, "We could not record the app change. Try again.");
        }
    }
}
