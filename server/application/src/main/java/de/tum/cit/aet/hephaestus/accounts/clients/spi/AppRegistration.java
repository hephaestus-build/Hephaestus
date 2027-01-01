package de.tum.cit.aet.hephaestus.accounts.clients.spi;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import java.util.Set;

/** Credentials and permissions that an integration asks the administrator to register. */
public record AppRegistration(
        IntegrationKind kind,
        Set<String> serverUrls,
        Set<String> scopes,
        Set<String> optionalScopes,
        boolean signingSecret) {
    public AppRegistration {
        serverUrls = Set.copyOf(serverUrls);
        scopes = Set.copyOf(scopes);
        optionalScopes = Set.copyOf(optionalScopes);
    }
}
