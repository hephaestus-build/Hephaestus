package de.tum.cit.aet.hephaestus.accounts.identities.apps;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.platform.security.ServerAddress;
import java.util.Set;

/** Credentials and permissions that an integration asks the administrator to register. */
public record AppRegistration(
        IntegrationKind kind,
        Set<ServerAddress> servers,
        Set<String> scopes,
        Set<String> optionalScopes,
        boolean signingSecret) {
    public AppRegistration {
        servers = Set.copyOf(servers);
        scopes = Set.copyOf(scopes);
        optionalScopes = Set.copyOf(optionalScopes);
    }
}
