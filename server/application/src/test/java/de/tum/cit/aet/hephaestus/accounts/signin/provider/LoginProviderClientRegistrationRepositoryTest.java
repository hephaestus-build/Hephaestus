package de.tum.cit.aet.hephaestus.accounts.signin.provider;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.provider.LoginProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.provider.LoginProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.sessions.auth.AuthProperties;
import de.tum.cit.aet.hephaestus.accounts.sessions.auth.AuthPropertiesFixture;
import de.tum.cit.aet.hephaestus.platform.security.OutlineOriginPolicy;
import de.tum.cit.aet.hephaestus.platform.security.ScmEgressProperties;
import de.tum.cit.aet.hephaestus.platform.security.ScmServerEndpointPolicy;
import de.tum.cit.aet.hephaestus.platform.security.SystemSecrets;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationContext;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.OfflineNetwork;
import de.tum.cit.aet.hephaestus.testconfig.TestSystemSecrets;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.web.DefaultOAuth2AuthorizationRequestResolver;

class LoginProviderClientRegistrationRepositoryTest extends BaseUnitTest {

    private static final FigmaApp.Registration FIGMA_APP = new FigmaApp.Registration(
            "figma",
            "https://figma.example",
            "current_user:read file_content:read file_versions:read",
            "https://figma.example/oauth",
            "https://api.example/v1/oauth/token",
            "https://api.example/v1/me");
    private static final AuthProperties AUTH = AuthPropertiesFixture.defaults();
    private static final SystemSecrets SECRETS = TestSystemSecrets.systemSecrets("0123456789abcdef0123456789abcdef");

    @BeforeAll
    static void declarePublicHosts() {
        OfflineNetwork.answer("gitlab.lrz.de", OfflineNetwork.PUBLIC_ADDRESS);
    }

    private static final Set<String> STABLE_SUBJECT_ATTRIBUTES = Set.of("id", "sub");
    private static final ScmServerEndpointPolicy ENDPOINTS =
            new ScmServerEndpointPolicy(new MockEnvironment(), new ScmEgressProperties(List.of()));

    // Only the OIDC tests read an issuer, and they mock its discovery.
    private static final OidcDiscovery DISCOVERY = mock(OidcDiscovery.class);

    private static final OutlineOriginPolicy OUTLINE_ORIGINS =
            new OutlineOriginPolicy(Set.of("https://wiki.example.com"));

    private static LoginProvider provider(
            String registrationId, LoginProvider.ProviderType type, String baseUrl, String scopes) {
        LoginProvider p = new LoginProvider();
        p.setRegistrationId(registrationId);
        p.setType(type);
        p.setDisplayName(registrationId);
        p.setBaseUrl(baseUrl);
        p.setClientId("client-id");
        p.replaceClientSecret("client-secret", SECRETS);
        p.setScopes(scopes);
        p.setEnabled(true);
        return p;
    }

    @Test
    void shouldBuildAnOidcRegistrationFromTheDiscoveredEndpointsWithoutUserInfo() {
        LoginProviderRepository repo = mock(LoginProviderRepository.class);
        LoginProvider oidc = provider(
                "school", LoginProvider.ProviderType.OIDC, "https://login.example.org/realms/school", "openid email");
        when(repo.findByRegistrationId("school")).thenReturn(Optional.of(oidc));
        OidcDiscovery discovery = mock(OidcDiscovery.class);
        when(discovery.discover("https://login.example.org/realms/school"))
                .thenReturn(new OidcDiscovery.Result(
                        new OidcDiscovery.Endpoints(
                                "https://login.example.org/realms/school",
                                "https://login.example.org/realms/school/auth",
                                "https://login.example.org/realms/school/token",
                                "https://login.example.org/realms/school/certs"),
                        ""));

        ClientRegistration registration = new LoginProviderClientRegistrationRepository(
                        repo,
                        "https://hephaestus.build/api",
                        OUTLINE_ORIGINS,
                        ENDPOINTS,
                        SECRETS,
                        discovery,
                        FIGMA_APP,
                        AUTH)
                .findByRegistrationId("school");

        assertNotNull(registration);
        var details = registration.getProviderDetails();
        assertThat(details.getIssuerUri()).isEqualTo("https://login.example.org/realms/school");
        assertThat(details.getJwkSetUri()).isEqualTo("https://login.example.org/realms/school/certs");
        assertThat(details.getUserInfoEndpoint().getUri()).isNullOrEmpty();
        assertThat(details.getUserInfoEndpoint().getUserNameAttributeName()).isEqualTo("sub");
        assertThat(LoginProviderClientRegistrationRepository.isOidcProvider(registration))
                .isTrue();
    }

    /** Another server can replace a row under the same registration id; the old registration must not survive it. */
    @Test
    void shouldRebuildTheRegistrationWhenTheRowUnderItsIdWasReplaced() {
        LoginProviderRepository repo = mock(LoginProviderRepository.class);
        LoginProvider gitlab =
                provider("school", LoginProvider.ProviderType.GITLAB, "https://gitlab.lrz.de", "read_user");
        gitlab.setId(1L);
        LoginProvider oidc = provider(
                "school", LoginProvider.ProviderType.OIDC, "https://login.example.org/realms/school", "openid");
        oidc.setId(2L);
        when(repo.findByRegistrationId("school"))
                .thenReturn(Optional.of(gitlab))
                .thenReturn(Optional.of(oidc));
        OidcDiscovery discovery = mock(OidcDiscovery.class);
        when(discovery.discover(any())).thenReturn(new OidcDiscovery.Result(null, "unreachable"));
        var registrations = new LoginProviderClientRegistrationRepository(
                repo, "https://hephaestus.build/api", OUTLINE_ORIGINS, ENDPOINTS, SECRETS, discovery, FIGMA_APP, AUTH);

        assertThat(registrations.findByRegistrationId("school")).isNotNull();
        assertThat(registrations.findByRegistrationId("school")).isNull();
    }

    @Test
    void shouldNotOfferAnOidcProviderWhenItsIssuerCannotBeRead() {
        LoginProviderRepository repo = mock(LoginProviderRepository.class);
        LoginProvider github = provider("github", LoginProvider.ProviderType.GITHUB, "https://github.com", "read:user");
        LoginProvider oidc = provider(
                "school", LoginProvider.ProviderType.OIDC, "https://login.example.org/realms/school", "openid");
        when(repo.findByEnabledTrueOrderByDisplayNameAsc()).thenReturn(List.of(github, oidc));
        when(repo.findByRegistrationId("school")).thenReturn(Optional.of(oidc));
        OidcDiscovery discovery = mock(OidcDiscovery.class);
        when(discovery.discover(any())).thenReturn(new OidcDiscovery.Result(null, "unreachable"));
        var registrations = new LoginProviderClientRegistrationRepository(
                repo, "https://hephaestus.build/api", OUTLINE_ORIGINS, ENDPOINTS, SECRETS, discovery, FIGMA_APP, AUTH);

        assertThat(registrations.listRegistrations())
                .extracting(ClientRegistration::getRegistrationId)
                .containsExactly("github");
        assertThat(registrations.findByRegistrationId("school")).isNull();
    }

    @Test
    void shouldOfferOnlyTheEnabledInstanceFigmaAppForSignIn() {
        var repo = mock(LoginProviderRepository.class);
        var figma = provider("figma", LoginProvider.ProviderType.FIGMA, "https://figma.example", FIGMA_APP.scopes());
        when(repo.findByRegistrationId("figma")).thenReturn(Optional.of(figma));
        var registrations = new LoginProviderClientRegistrationRepository(
                repo, "https://app.example/api", OUTLINE_ORIGINS, ENDPOINTS, SECRETS, DISCOVERY, FIGMA_APP, AUTH);
        assertThat(figma.getType().signsIn()).isTrue();
        assertThat(figma.getType().isLinkOnly()).isFalse();
        var registration = registrations.findByRegistrationId("figma");
        assertNotNull(registration);
        assertThat(registration.getRedirectUri()).isEqualTo("https://app.example/api/login/oauth2/code/figma");
        assertThat(registration.getProviderDetails().getAuthorizationUri()).isEqualTo("https://figma.example/oauth");
        assertThat(registration.getProviderDetails().getTokenUri()).isEqualTo("https://api.example/v1/oauth/token");
        assertThat(registration.getProviderDetails().getUserInfoEndpoint().getUri())
                .isEqualTo("https://api.example/v1/me");
        when(repo.findByEnabledTrueOrderByDisplayNameAsc()).thenReturn(List.of(figma));
        assertThat(registrations.listRegistrations()).containsExactly(registration);
        figma.setRegistrationId("workspace-app");
        assertThat(registrations.listRegistrations()).isEmpty();
        figma.setRegistrationId("figma");
        figma.setBaseUrl("https://other.example");
        assertThat(registrations.findByRegistrationId("figma")).isNull();
    }

    @ParameterizedTest
    // An OIDC registration needs its issuer's discovery document, which the OIDC tests mock.
    @EnumSource(
            value = LoginProvider.ProviderType.class,
            names = {"OIDC", "FIGMA"},
            mode = EnumSource.Mode.EXCLUDE)
    void shouldPinCallbackToApexWhenAuthorizationRequestUsesTenantHost(LoginProvider.ProviderType type) {
        LoginProviderRepository repo = mock(LoginProviderRepository.class);
        when(repo.findByRegistrationId("provider"))
                .thenReturn(Optional.of(provider("provider", type, "https://wiki.example.com", "openid profile")));
        var registrations = new LoginProviderClientRegistrationRepository(
                repo, "https://hephaestus.build/api", OUTLINE_ORIGINS, ENDPOINTS, SECRETS, DISCOVERY, FIGMA_APP, AUTH);
        var request = new MockHttpServletRequest("GET", "/oauth2/authorization/provider");
        request.setServletPath("/oauth2/authorization/provider");
        request.setScheme("https");
        request.setServerName("ls1intum.hephaestus.build");
        request.setServerPort(443);
        request.addHeader("Host", "ls1intum.hephaestus.build");
        request.addHeader("X-Forwarded-Host", "evil.example");
        var authorization =
                new DefaultOAuth2AuthorizationRequestResolver(registrations, "/oauth2/authorization").resolve(request);
        assertNotNull(authorization);
        assertThat(authorization.getRedirectUri()).isEqualTo("https://hephaestus.build/api/login/oauth2/code/provider");
    }

    @Test
    void everyRegistration_usesStableSubjectAttribute() {
        LoginProviderRepository repo = mock(LoginProviderRepository.class);
        when(repo.findByEnabledTrueOrderByDisplayNameAsc())
                .thenReturn(List.of(
                        provider(
                                "github",
                                LoginProvider.ProviderType.GITHUB,
                                "https://github.com",
                                "read:user user:email"),
                        provider(
                                "gitlab-lrz",
                                LoginProvider.ProviderType.GITLAB,
                                "https://gitlab.lrz.de",
                                "openid profile")));

        List<ClientRegistration> registrations = new LoginProviderClientRegistrationRepository(
                        repo,
                        "https://hephaestus.build",
                        OUTLINE_ORIGINS,
                        ENDPOINTS,
                        SECRETS,
                        DISCOVERY,
                        FIGMA_APP,
                        AUTH)
                .listRegistrations();

        assertThat(registrations).hasSize(2);
        for (ClientRegistration registration : registrations) {
            assertThat(registration.getProviderDetails().getUserInfoEndpoint().getUserNameAttributeName())
                    .as(
                            "'%s' must key the principal on an IdP-stable subject (nOAuth defence)",
                            registration.getRegistrationId())
                    .isIn(STABLE_SUBJECT_ATTRIBUTES);
        }
    }

    @Test
    void slackIsAnOidcProviderKeyedOnSubAndDiscoverableForAccountLinking() {
        LoginProviderRepository repo = mock(LoginProviderRepository.class);
        when(repo.findByEnabledTrueOrderByDisplayNameAsc())
                .thenReturn(List.of(
                        provider(
                                "github",
                                LoginProvider.ProviderType.GITHUB,
                                "https://github.com",
                                "read:user user:email"),
                        provider(
                                "slack",
                                LoginProvider.ProviderType.SLACK,
                                "https://slack.com",
                                "openid profile email")));
        when(repo.findByRegistrationId("slack"))
                .thenReturn(Optional.of(provider(
                        "slack", LoginProvider.ProviderType.SLACK, "https://slack.com", "openid profile email")));

        LoginProviderClientRegistrationRepository repository = new LoginProviderClientRegistrationRepository(
                repo, "https://hephaestus.build", OUTLINE_ORIGINS, ENDPOINTS, SECRETS, DISCOVERY, FIGMA_APP, AUTH);

        List<ClientRegistration> picker = repository.listRegistrations();
        assertThat(picker).extracting(ClientRegistration::getRegistrationId).containsExactly("github", "slack");

        ClientRegistration slack = repository.findByRegistrationId("slack");
        assertNotNull(slack);
        assertThat(slack.getProviderDetails().getAuthorizationUri())
                .isEqualTo("https://slack.com/openid/connect/authorize");
        assertThat(slack.getProviderDetails().getTokenUri()).isEqualTo("https://slack.com/api/openid.connect.token");
        assertThat(slack.getProviderDetails().getUserInfoEndpoint().getUri())
                .isEqualTo("https://slack.com/api/openid.connect.userInfo");
        assertThat(slack.getProviderDetails().getJwkSetUri()).isEqualTo("https://slack.com/openid/connect/keys");
        assertThat(slack.getProviderDetails().getUserInfoEndpoint().getUserNameAttributeName())
                .isEqualTo("sub");
    }

    @Test
    void primaryProviderSatisfiesSignInReadiness() {
        LoginProviderRepository repo = mock(LoginProviderRepository.class);
        when(repo.findByEnabledTrueOrderByDisplayNameAsc())
                .thenReturn(List.of(provider("github", LoginProvider.ProviderType.GITHUB, "https://github.com", "")));

        assertThat(registrations(repo, AUTH).hasEnabledPrimarySignInProvider()).isTrue();
    }

    @Test
    void signInReadinessCountsOnlyProvidersThatCanSignIn() {
        LoginProviderRepository repo = mock(LoginProviderRepository.class);
        when(repo.findByEnabledTrueOrderByDisplayNameAsc())
                .thenReturn(List.of(
                        provider("slack", LoginProvider.ProviderType.SLACK, "https://slack.com", ""),
                        provider("outline", LoginProvider.ProviderType.OUTLINE, "https://wiki.example.com", "")));

        assertThat(registrations(repo, AUTH).hasEnabledPrimarySignInProvider()).isFalse();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldCountFigmaForSignInReadinessOnlyWhileItMayCreateTheFirstAccount(boolean allowAccountCreation) {
        LoginProviderRepository repo = mock(LoginProviderRepository.class);
        when(repo.findByEnabledTrueOrderByDisplayNameAsc())
                .thenReturn(List.of(provider(
                        "figma", LoginProvider.ProviderType.FIGMA, "https://figma.example", FIGMA_APP.scopes())));
        var seed = new AuthProperties.LoginProviderSeed(
                LoginProvider.ProviderType.FIGMA,
                "https://figma.example",
                "client",
                "secret",
                "Figma",
                allowAccountCreation);

        assertThat(registrations(repo, AuthPropertiesFixture.withLoginProviders(Map.of("figma", seed)))
                        .hasEnabledPrimarySignInProvider())
                .isEqualTo(allowAccountCreation);
    }

    private static LoginProviderClientRegistrationRepository registrations(
            LoginProviderRepository repo, AuthProperties auth) {
        return new LoginProviderClientRegistrationRepository(
                repo, "https://hephaestus.build", OUTLINE_ORIGINS, ENDPOINTS, SECRETS, DISCOVERY, FIGMA_APP, auth);
    }

    @Test
    void shouldKeepTheSameRegistrationIdAndItsEvictionLocalToTheHost() {
        var repo = mock(LoginProviderRepository.class);
        var a = new OrganizationContext(1, "one.example.test", true);
        var b = new OrganizationContext(2, "two.example.test", false);
        var first = provider("github", LoginProvider.ProviderType.GITHUB, "https://github.com", "read:user");
        var second = provider("github", LoginProvider.ProviderType.GITHUB, "https://github.com", "read:user");
        second.setClientId("client-two");
        when(repo.findByRegistrationId("github"))
                .thenAnswer(call ->
                        Optional.of(OrganizationContext.current().orElseThrow().equals(a) ? first : second));
        var registrations = registrations(repo, AUTH);
        var one = a.bind().call(() -> registrations.findByRegistrationId("github"));
        var two = b.bind().call(() -> registrations.findByRegistrationId("github"));
        assertNotNull(one);
        assertNotNull(two);
        assertThat(one.getClientId()).isEqualTo("client-id");
        assertThat(two.getClientId()).isEqualTo("client-two");
        assertThat(one.getRedirectUri()).startsWith("https://one.example.test/");
        assertThat(two.getRedirectUri()).startsWith("https://two.example.test/");
        b.bind().run(() -> registrations.evict("github"));
        assertThat(a.bind().call(() -> registrations.findByRegistrationId("github")))
                .isSameAs(one);
        assertThat(b.bind().call(() -> registrations.findByRegistrationId("github")))
                .isNotSameAs(two);
    }

    @Test
    void shouldUseSeparateCloudAndEnterpriseEndpoints() {
        var repo = mock(LoginProviderRepository.class);
        var cloud = provider("cloud", LoginProvider.ProviderType.GITHUB, "https://github.com", "read:user");
        var enterprise = provider("campus", LoginProvider.ProviderType.GITHUB, "https://git.example.test", "read:user");
        when(repo.findByRegistrationId("campus")).thenReturn(Optional.of(enterprise));
        when(repo.findByRegistrationId("cloud")).thenReturn(Optional.of(cloud));
        var registrations = registrations(repo, AUTH);
        var campus = registrations.findByRegistrationId("campus");
        assertNotNull(campus);
        assertThat(campus.getProviderDetails().getAuthorizationUri())
                .isEqualTo("https://git.example.test/login/oauth/authorize");
        assertThat(campus.getProviderDetails().getTokenUri())
                .isEqualTo("https://git.example.test/login/oauth/access_token");
        assertThat(campus.getProviderDetails().getUserInfoEndpoint().getUri())
                .isEqualTo("https://git.example.test/api/v3/user");
        var github = registrations.findByRegistrationId("cloud");
        assertNotNull(github);
        assertThat(github.getProviderDetails().getUserInfoEndpoint().getUri()).isEqualTo("https://api.github.com/user");
    }

    @Test
    void outlineIsPlainOauth2KeyedOnIdWithAuthInfoUserinfo() {
        LoginProviderRepository repo = mock(LoginProviderRepository.class);
        when(repo.findByRegistrationId("outline"))
                .thenReturn(Optional.of(
                        provider("outline", LoginProvider.ProviderType.OUTLINE, "https://wiki.example.com", "read")));

        ClientRegistration outline = new LoginProviderClientRegistrationRepository(
                        repo,
                        "https://hephaestus.build",
                        OUTLINE_ORIGINS,
                        ENDPOINTS,
                        SECRETS,
                        DISCOVERY,
                        FIGMA_APP,
                        AUTH)
                .findByRegistrationId("outline");

        assertNotNull(outline);
        assertThat(outline.getProviderDetails().getAuthorizationUri())
                .isEqualTo("https://wiki.example.com/oauth/authorize");
        assertThat(outline.getProviderDetails().getTokenUri()).isEqualTo("https://wiki.example.com/oauth/token");
        assertThat(outline.getProviderDetails().getUserInfoEndpoint().getUri())
                .isEqualTo("https://wiki.example.com/api/auth.info");
        assertThat(outline.getProviderDetails().getJwkSetUri()).isNull();
        assertThat(outline.getProviderDetails().getUserInfoEndpoint().getUserNameAttributeName())
                .isEqualTo("id");
    }

    @Test
    void outlineRegistrationDisappearsAfterOriginApprovalIsRemoved() {
        LoginProviderRepository repo = mock(LoginProviderRepository.class);
        when(repo.findByRegistrationId("outline"))
                .thenReturn(Optional.of(
                        provider("outline", LoginProvider.ProviderType.OUTLINE, "https://wiki.example.com", "read")));

        ClientRegistration outline = new LoginProviderClientRegistrationRepository(
                        repo,
                        "https://hephaestus.build",
                        new OutlineOriginPolicy(Set.of()),
                        ENDPOINTS,
                        SECRETS,
                        DISCOVERY,
                        FIGMA_APP,
                        AUTH)
                .findByRegistrationId("outline");

        assertThat(outline).isNull();
    }

    @Test
    void gitlabEndpointsHangOffTheInstanceBaseUrl() {
        LoginProviderRepository repo = mock(LoginProviderRepository.class);
        when(repo.findByRegistrationId("gitlab-lrz"))
                .thenReturn(Optional.of(
                        provider("gitlab-lrz", LoginProvider.ProviderType.GITLAB, "https://gitlab.lrz.de", "openid")));

        ClientRegistration reg = new LoginProviderClientRegistrationRepository(
                        repo,
                        "https://hephaestus.build",
                        OUTLINE_ORIGINS,
                        ENDPOINTS,
                        SECRETS,
                        DISCOVERY,
                        FIGMA_APP,
                        AUTH)
                .findByRegistrationId("gitlab-lrz");

        assertNotNull(reg);
        assertThat(reg.getProviderDetails().getAuthorizationUri()).isEqualTo("https://gitlab.lrz.de/oauth/authorize");
        assertThat(reg.getProviderDetails().getTokenUri()).isEqualTo("https://gitlab.lrz.de/oauth/token");
        assertThat(reg.getProviderDetails().getUserInfoEndpoint().getUri())
                .isEqualTo("https://gitlab.lrz.de/api/v4/user");
    }

    @Test
    void redirectUri_carriesTheConfiguredApiBasePath() {
        LoginProviderRepository repo = mock(LoginProviderRepository.class);
        when(repo.findByRegistrationId("github"))
                .thenReturn(Optional.of(
                        provider("github", LoginProvider.ProviderType.GITHUB, "https://github.com", "read:user")));

        ClientRegistration prefixed = new LoginProviderClientRegistrationRepository(
                        repo,
                        "https://hephaestus.build/api",
                        OUTLINE_ORIGINS,
                        ENDPOINTS,
                        SECRETS,
                        DISCOVERY,
                        FIGMA_APP,
                        AUTH)
                .findByRegistrationId("github");
        assertNotNull(prefixed);
        assertThat(prefixed.getRedirectUri()).isEqualTo("https://hephaestus.build/api/login/oauth2/code/github");

        ClientRegistration root = new LoginProviderClientRegistrationRepository(
                        repo,
                        "https://hephaestus.build",
                        OUTLINE_ORIGINS,
                        ENDPOINTS,
                        SECRETS,
                        DISCOVERY,
                        FIGMA_APP,
                        AUTH)
                .findByRegistrationId("github");
        assertNotNull(root);
        assertThat(root.getRedirectUri()).isEqualTo("https://hephaestus.build/login/oauth2/code/github");
    }

    @Test
    void shouldEndSignInAtAStoredGitLabWhenItLeavesTheList() {
        var repo = mock(LoginProviderRepository.class);
        var stored = provider("corp", LoginProvider.ProviderType.GITLAB, "https://10.20.30.40", "read_user");
        when(repo.findByRegistrationId("corp")).thenReturn(Optional.of(stored));
        when(repo.findByEnabledTrueOrderByDisplayNameAsc()).thenReturn(List.of(stored));
        var listed =
                new ScmServerEndpointPolicy(new MockEnvironment(), new ScmEgressProperties(List.of("10.20.30.40")));

        var admitted = new LoginProviderClientRegistrationRepository(
                repo, "https://hephaestus.build", OUTLINE_ORIGINS, listed, SECRETS, DISCOVERY, FIGMA_APP, AUTH);
        assertNotNull(admitted.findByRegistrationId("corp"));
        assertThat(admitted.listRegistrations()).hasSize(1);

        var removed = new LoginProviderClientRegistrationRepository(
                repo, "https://hephaestus.build", OUTLINE_ORIGINS, ENDPOINTS, SECRETS, DISCOVERY, FIGMA_APP, AUTH);
        assertThat(removed.findByRegistrationId("corp")).isNull();
        assertThat(removed.listRegistrations()).isEmpty();
    }
}
