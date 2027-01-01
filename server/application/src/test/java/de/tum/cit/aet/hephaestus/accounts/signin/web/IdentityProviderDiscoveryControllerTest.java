package de.tum.cit.aet.hephaestus.accounts.signin.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.provider.LoginProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderCatalog;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identities.web.IdentityProviderUse;
import de.tum.cit.aet.hephaestus.accounts.signin.dev.DevLoginService;
import de.tum.cit.aet.hephaestus.accounts.signin.provider.LoginProviderService;
import de.tum.cit.aet.hephaestus.accounts.signin.web.IdentityProviderDiscoveryController.IdentityProviderViewDTO;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.core.AuthorizationGrantType;

/**
 * Unit coverage for the OAuth-registration → discovery mapping in {@link IdentityProviderDiscoveryController}: the
 * provider type comes from the configured {@code login_provider} row only, and {@code baseUrlOf} reconstructs
 * scheme://host[:port], incl. the host-less fallback.
 */
class IdentityProviderDiscoveryControllerTest extends BaseUnitTest {

    private static ClientRegistration registration(String authorizationUri) {
        return registration("p", authorizationUri);
    }

    private static ClientRegistration registration(String registrationId, String authorizationUri) {
        return ClientRegistration.withRegistrationId(registrationId)
                .clientId("client")
                .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
                .redirectUri("{baseUrl}/login/oauth2/code/" + registrationId)
                .authorizationUri(authorizationUri)
                .tokenUri("https://example.com/token")
                .build();
    }

    @Test
    @DisplayName("a self-hosted GitLab on a non-default port keeps the port in baseUrl")
    void selfHostedGitlabWithPort() {
        ClientRegistration reg = registration("https://gitlab.example.com:8443/oauth/authorize");
        assertThat(IdentityProviderDiscoveryController.baseUrlOf(reg)).isEqualTo("https://gitlab.example.com:8443");
    }

    @Test
    @DisplayName(
            "an OIDC provider is its exact issuer, path and trailing slash included, as its linked identities report it")
    void oidcProviderIsItsIssuer() {
        ClientRegistration reg = ClientRegistration.withRegistrationId("school")
                .clientId("client")
                .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
                .redirectUri("{baseUrl}/login/oauth2/code/school")
                .authorizationUri("https://sso.example.org/auth")
                .tokenUri("https://sso.example.org/token")
                .issuerUri("https://login.example.org/realms/students/")
                .build();
        assertThat(IdentityProviderDiscoveryController.issuerOf(reg))
                .isEqualTo("https://login.example.org/realms/students/");
    }

    @Test
    @DisplayName("GitLab.com (default port) has a port-less origin")
    void gitlabDotComDefaultPort() {
        ClientRegistration reg = registration("https://gitlab.com/oauth/authorize");
        assertThat(IdentityProviderDiscoveryController.baseUrlOf(reg)).isEqualTo("https://gitlab.com");
    }

    @Test
    @DisplayName("The registered provider determines how the client can use each option")
    void rowTypeDeterminesUse() {
        var catalog = mock(IdentityProviderCatalog.class);
        var providers = mock(LoginProviderService.class);
        // The authorization URL alone cannot distinguish Outline from GitLab.
        when(catalog.listRegistrations())
                .thenReturn(List.of(
                        registration("wiki", "https://wiki.example.com/oauth/authorize"),
                        registration("code", "https://code.example.com/oauth/authorize"),
                        registration("design", "https://www.figma.com/oauth")));
        when(providers.listEnabled())
                .thenReturn(List.of(
                        provider("wiki", LoginProvider.ProviderType.OUTLINE),
                        provider("code", LoginProvider.ProviderType.GITLAB),
                        provider("design", LoginProvider.ProviderType.FIGMA)));

        var views = new IdentityProviderDiscoveryController(catalog, providers, mock(DevLoginService.class))
                .list()
                .getBody();

        assertThat(views)
                .extracting(
                        IdentityProviderViewDTO::registrationId,
                        IdentityProviderViewDTO::providerType,
                        IdentityProviderViewDTO::use)
                .containsExactly(
                        tuple("wiki", "OUTLINE", IdentityProviderUse.LINK_ONLY),
                        tuple("code", "GITLAB", IdentityProviderUse.SIGN_IN),
                        tuple("design", "FIGMA", IdentityProviderUse.SIGN_IN));
    }

    @Test
    @DisplayName("a registration without a configured provider is not listed")
    void registrationWithoutProviderIsNotListed() {
        var catalog = mock(IdentityProviderCatalog.class);
        when(catalog.listRegistrations())
                .thenReturn(List.of(registration("p", "https://github.com/login/oauth/authorize")));

        var views = new IdentityProviderDiscoveryController(
                        catalog, mock(LoginProviderService.class), mock(DevLoginService.class))
                .list()
                .getBody();

        assertThat(views).isEmpty();
    }

    @Test
    void workspaceServerAtTheSameAddressCanOnlyLinkAccounts() {
        var organization = new IdentityProviderLookup.Provider(12L, IdentityProviderType.GITHUB, "https://github.com");
        var workspace =
                new IdentityProviderLookup.Provider(13L, IdentityProviderType.GITHUB, "https://github.com", 90L);
        assertThat(IdentityProviderUse.forIdentity(organization)).isEqualTo(IdentityProviderUse.SIGN_IN);
        assertThat(IdentityProviderUse.forIdentity(workspace)).isEqualTo(IdentityProviderUse.LINK_ONLY);
    }

    private static LoginProvider provider(String registrationId, LoginProvider.ProviderType type) {
        var provider = new LoginProvider();
        provider.setRegistrationId(registrationId);
        provider.setType(type);
        return provider;
    }

    @Test
    @DisplayName("a host-less (opaque) authorization URI has an empty baseUrl")
    void hostlessUriHasEmptyBaseUrl() {
        // An opaque URI parses but has a null host, without depending on the builder accepting a null
        // authorizationUri.
        ClientRegistration reg = registration("urn:example:authorize");
        assertThat(IdentityProviderDiscoveryController.baseUrlOf(reg)).isEmpty();
    }
}
