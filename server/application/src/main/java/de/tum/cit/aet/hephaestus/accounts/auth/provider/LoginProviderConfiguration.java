package de.tum.cit.aet.hephaestus.accounts.auth.provider;

import de.tum.cit.aet.hephaestus.accounts.auth.AuthProperties;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.PinnedOAuthApp;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.OutlineOriginPolicy;
import de.tum.cit.aet.hephaestus.platform.security.ScmServerEndpointPolicy;
import de.tum.cit.aet.hephaestus.platform.security.SystemSecrets;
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
    private final PinnedOAuthApp app;

    public LoginProviderConfiguration(PinnedOAuthApp app) {
        this.app = app;
    }

    @Bean
    public LoginProviderClientRegistrationRepository loginProviderClientRegistrationRepository(
            LoginProviderRepository loginProviderRepository,
            AuthProperties authProperties,
            OutlineOriginPolicy outlineOriginPolicy,
            ScmServerEndpointPolicy scmEndpoints,
            SystemSecrets secrets,
            OidcDiscovery oidcDiscovery) {
        var seed = authProperties.loginProviders().get(app.registrationId());
        return new LoginProviderClientRegistrationRepository(
                loginProviderRepository,
                authProperties.apiBaseUrl(),
                outlineOriginPolicy,
                scmEndpoints,
                secrets,
                oidcDiscovery,
                app.registration(seed == null ? null : seed.baseUrl()),
                authProperties);
    }

    @Bean
    public OidcDiscovery oidcDiscovery(ScmServerEndpointPolicy scmEndpoints, ObjectMapper objectMapper) {
        return new OidcDiscovery(scmEndpoints, objectMapper);
    }
}
