package de.tum.cit.aet.hephaestus.accounts.identities.apps;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.platform.security.ServerAddress;
import java.util.Set;
import java.util.stream.Collectors;

/** Credentials and permissions that an integration asks the administrator to register. */
public record AppRegistration(
        IntegrationKind kind,
        Set<String> serverUrls,
        Set<String> scopes,
        Set<String> optionalScopes,
        boolean signingSecret) {
    public AppRegistration {
        serverUrls =
                serverUrls.stream().map(url -> new ServerAddress(url).value()).collect(Collectors.toUnmodifiableSet());
        scopes = Set.copyOf(scopes);
        optionalScopes = Set.copyOf(optionalScopes);
    }
}
