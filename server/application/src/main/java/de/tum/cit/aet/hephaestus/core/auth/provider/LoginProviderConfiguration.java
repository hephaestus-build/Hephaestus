package de.tum.cit.aet.hephaestus.core.auth.provider;

import de.tum.cit.aet.hephaestus.core.auth.AuthProperties;
import de.tum.cit.aet.hephaestus.core.auth.spi.FigmaIdentity;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.core.security.OutlineOriginPolicy;
import de.tum.cit.aet.hephaestus.core.security.ScmServerEndpointPolicy;
import de.tum.cit.aet.hephaestus.core.security.SystemSecrets;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.ObjectMapper;

/**
 * Wires the login {@link LoginProviderClientRegistrationRepository} from the {@code login_provider}
 * store. Exposing it as the concrete type registers it under {@code ClientRegistrationRepository}
 * (Spring Security's {@code oauth2Login}), {@code IdentityProviderCatalog} (the discovery controller),
 * and {@code Iterable<ClientRegistration>}.
 */
@ConditionalOnServerRole
@Configuration
public class LoginProviderConfiguration {
    private final FigmaIdentity figma;

    public LoginProviderConfiguration(FigmaIdentity figma) {
        this.figma = figma;
    }

    @Bean
    public LoginProviderClientRegistrationRepository loginProviderClientRegistrationRepository(
            LoginProviderRepository loginProviderRepository,
            AuthProperties authProperties,
            OutlineOriginPolicy outlineOriginPolicy,
            ScmServerEndpointPolicy scmEndpoints,
            SystemSecrets secrets,
            OidcDiscovery oidcDiscovery) {
        var seed = authProperties.loginProviders().get(FigmaApp.ID);
        String origin = seed == null ? "" : figma.requireConsentOrigin(seed.baseUrl());
        return new LoginProviderClientRegistrationRepository(
                loginProviderRepository,
                authProperties.apiBaseUrl(),
                outlineOriginPolicy,
                scmEndpoints,
                secrets,
                oidcDiscovery,
                new FigmaApp(origin, figma.apiOrigin()));
    }

    @Bean
    public OidcDiscovery oidcDiscovery(ScmServerEndpointPolicy scmEndpoints, ObjectMapper objectMapper) {
        return new OidcDiscovery(scmEndpoints, objectMapper);
    }
}
