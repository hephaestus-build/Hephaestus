package de.tum.cit.aet.hephaestus.accounts.auth.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.provider.LoginProvider;
import de.tum.cit.aet.hephaestus.accounts.auth.provider.LoginProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.PinnedOAuthApp;
import de.tum.cit.aet.hephaestus.platform.security.ScmEgressProperties;
import de.tum.cit.aet.hephaestus.platform.security.ScmServerEndpointPolicy;
import de.tum.cit.aet.hephaestus.platform.security.SecurityHeaders;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.OfflineNetwork;
import java.net.URI;
import java.net.UnknownHostException;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.restclient.RestTemplateBuilder;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClient;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.security.oauth2.client.endpoint.OAuth2AuthorizationCodeGrantRequest;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.userinfo.OAuth2UserRequest;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.OAuth2AccessToken;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationExchange;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationResponse;
import org.springframework.security.oauth2.core.user.DefaultOAuth2User;
import org.springframework.web.client.RestClient;
import org.springframework.web.reactive.function.client.WebClient;

/** A sign-in sends the client secret and a user token, so it follows the same connect-time check as the API clients. */
@SuppressWarnings(
        "removal") // The config takes the deprecated RestTemplateBuilder: Spring Security 7.2 needs RestOperations.
class AuthSecurityConfigGuardedClientsTest extends BaseUnitTest {
    private static final String REBOUND = "https://signin-rebound.corp.example";

    @BeforeAll
    static void declareRebind() {
        OfflineNetwork.answer("api.github.com", "127.0.0.1");
        OfflineNetwork.answer("signin-rebound.corp.example", "169.254.169.254");
        OfflineNetwork.answer("api.github.com.signin-rebound.corp.example", "169.254.169.254");
    }

    private static AuthSecurityConfig config() {
        return config(mock(PinnedOAuthApp.class));
    }

    private static AuthSecurityConfig config(PinnedOAuthApp figma) {
        return new AuthSecurityConfig(
                mock(LoginProviderRepository.class),
                RestClient.builder(),
                new RestTemplateBuilder(),
                WebClient.builder(),
                new ScmServerEndpointPolicy(
                        new MockEnvironment(), WebClient.builder(), new ScmEgressProperties(List.of())),
                new SecurityHeaders(URI.create("https://hephaestus.build")),
                figma);
    }

    @Test
    void figmaUsesTheStableIdEvenWhenTheHandleIsAbsent() {
        var figma = mock(PinnedOAuthApp.class);
        when(figma.profile("test-token"))
                .thenReturn(Optional.of(new PinnedOAuthApp.Profile("stable-id", "Figma account")));
        var registration = ClientRegistration.withClientRegistration(registration())
                .providerConfigurationMetadata(Map.of("hephaestus.pinned-provider", true))
                .build();
        var token = new OAuth2AccessToken(
                OAuth2AccessToken.TokenType.BEARER,
                "test-token",
                Instant.now(),
                Instant.now().plusSeconds(60));
        var user = config(figma).oauthUserService().loadUser(new OAuth2UserRequest(registration, token));
        assertNotNull(user);
        assertThat(user.getName()).isEqualTo("stable-id");
        assertThat(user.getAttributes()).containsOnlyKeys("id");
    }

    @Test
    void shouldKeepNoProviderTokensOfAFinishedSignIn() {
        var token = new OAuth2AccessToken(OAuth2AccessToken.TokenType.BEARER, "token", Instant.now(), null);
        var user = new DefaultOAuth2User(List.of(new SimpleGrantedAuthority("ROLE_USER")), Map.of("id", "17"), "id");
        var clients = AuthSecurityConfig.discardedLoginClients();

        clients.saveAuthorizedClient(
                new OAuth2AuthorizedClient(registration(), "17", token),
                new OAuth2AuthenticationToken(user, user.getAuthorities(), "gitlab"));

        assertThat(clients.<OAuth2AuthorizedClient>loadAuthorizedClient("gitlab", "17"))
                .isNull();
    }

    private static ClientRegistration registration() {
        return ClientRegistration.withRegistrationId("gitlab")
                .clientId("id")
                .clientSecret("secret")
                .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
                .redirectUri("https://hephaestus.example/callback")
                .authorizationUri(REBOUND + "/oauth/authorize")
                .tokenUri(REBOUND + "/oauth/token")
                .userInfoUri(REBOUND + "/api/v4/user")
                .userNameAttributeName("id")
                .build();
    }

    @Test
    void shouldRefuseAtConnectTimeAUserInfoCallToAReboundAddress() {
        var token = new OAuth2AccessToken(OAuth2AccessToken.TokenType.BEARER, "token", Instant.now(), null);

        assertThatThrownBy(() -> config().oauthUserService().loadUser(new OAuth2UserRequest(registration(), token)))
                .hasRootCauseInstanceOf(UnknownHostException.class)
                .rootCause()
                .hasMessageContaining("(SSRF guard)");
    }

    @Test
    void shouldRefuseAtConnectTimeACodeExchangeToAReboundAddress() {
        var registration = registration();
        var request = OAuth2AuthorizationRequest.authorizationCode()
                .authorizationUri(REBOUND + "/oauth/authorize")
                .clientId("id")
                .redirectUri("https://hephaestus.example/callback")
                .state("state")
                .build();
        var response = OAuth2AuthorizationResponse.success("code")
                .redirectUri("https://hephaestus.example/callback")
                .state("state")
                .build();

        assertThatThrownBy(() -> config().guardedTokenClient()
                        .getTokenResponse(new OAuth2AuthorizationCodeGrantRequest(
                                registration, new OAuth2AuthorizationExchange(request, response))))
                .hasRootCauseInstanceOf(UnknownHostException.class)
                .rootCause()
                .hasMessageContaining("(SSRF guard)");
    }

    @Test
    void shouldGuardThePrimaryGitHubUserInfoCall() {
        var repository = mock(LoginProviderRepository.class);
        var github = new LoginProvider();
        github.setType(LoginProvider.ProviderType.GITHUB);
        when(repository.findByRegistrationId("github")).thenReturn(Optional.of(github));
        var config = new AuthSecurityConfig(
                repository,
                RestClient.builder(),
                new RestTemplateBuilder(),
                WebClient.builder(),
                new ScmServerEndpointPolicy(
                        new MockEnvironment(), WebClient.builder(), new ScmEgressProperties(List.of())),
                new SecurityHeaders(URI.create("https://hephaestus.build")),
                mock(PinnedOAuthApp.class));
        var registration = ClientRegistration.withClientRegistration(registration())
                .registrationId("github")
                .userInfoUri("https://api.github.com/user")
                .build();
        var token = new OAuth2AccessToken(OAuth2AccessToken.TokenType.BEARER, "token", Instant.now(), null);

        assertThatThrownBy(() -> config.oauthUserService().loadUser(new OAuth2UserRequest(registration, token)))
                .hasRootCauseInstanceOf(UnknownHostException.class)
                .rootCause()
                .hasMessageContaining("(SSRF guard)");
    }

    /** A GitLab whose URL only begins like GitHub's gets the guarded client, by its stored type. */
    @Test
    void shouldGiveAGitLabThatLooksLikeGitHubTheGuardedClient() {
        var repository = mock(LoginProviderRepository.class);
        var gitLab = new LoginProvider();
        gitLab.setType(LoginProvider.ProviderType.GITLAB);
        when(repository.findByRegistrationId("gitlab")).thenReturn(Optional.of(gitLab));
        var config = new AuthSecurityConfig(
                repository,
                RestClient.builder(),
                new RestTemplateBuilder(),
                WebClient.builder(),
                new ScmServerEndpointPolicy(
                        new MockEnvironment(), WebClient.builder(), new ScmEgressProperties(List.of())),
                new SecurityHeaders(URI.create("https://hephaestus.build")),
                mock(PinnedOAuthApp.class));
        var registration = ClientRegistration.withClientRegistration(registration())
                .userInfoUri("https://api.github.com.signin-rebound.corp.example/user")
                .build();
        var token = new OAuth2AccessToken(OAuth2AccessToken.TokenType.BEARER, "token", Instant.now(), null);

        assertThatThrownBy(() -> config.oauthUserService().loadUser(new OAuth2UserRequest(registration, token)))
                .hasRootCauseInstanceOf(UnknownHostException.class)
                .rootCause()
                .hasMessageContaining("(SSRF guard)");
    }
}
