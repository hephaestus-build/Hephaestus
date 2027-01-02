package de.tum.cit.aet.hephaestus.accounts.signin.provider;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.provider.LoginProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.provider.LoginProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.accounts.signin.auth.AuthProperties;
import de.tum.cit.aet.hephaestus.accounts.signin.auth.AuthPropertiesFixture;
import de.tum.cit.aet.hephaestus.platform.audit.auth.AuthEvent;
import de.tum.cit.aet.hephaestus.platform.audit.auth.AuthEventData;
import de.tum.cit.aet.hephaestus.platform.audit.auth.AuthEventLogger;
import de.tum.cit.aet.hephaestus.platform.audit.auth.AuthEventWriter;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PrivacyJournal;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.platform.security.OutlineOriginPolicy;
import de.tum.cit.aet.hephaestus.platform.security.ScmEgressProperties;
import de.tum.cit.aet.hephaestus.platform.security.ScmServerEndpointPolicy;
import de.tum.cit.aet.hephaestus.platform.security.ServerAddress;
import de.tum.cit.aet.hephaestus.platform.security.SystemSecrets;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.OfflineNetwork;
import de.tum.cit.aet.hephaestus.testconfig.TestSystemSecrets;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

/**
 * Pins the env → seed contract: a configured login provider is seeded once when absent, never
 * re-seeded when present (so an admin's later edits aren't clobbered), and unconfigured providers
 * are skipped. Providers are keyed by a stable, operator-chosen {@code registrationId} (e.g.
 * {@code gitlab-lrz}) and several seed in one boot.
 */
class LoginProviderServiceTest extends BaseUnitTest {

    private static final long PROVIDER_ID = 7;
    private static final SystemSecrets SECRETS = TestSystemSecrets.systemSecrets("0123456789abcdef0123456789abcdef");

    @BeforeAll
    static void declarePublicHosts() {
        OfflineNetwork.answer("gitlab.lrz.de", OfflineNetwork.PUBLIC_ADDRESS);
        OfflineNetwork.answer("gitlab.com", OfflineNetwork.PUBLIC_ADDRESS);
        OfflineNetwork.answer("login.example.org", OfflineNetwork.PUBLIC_ADDRESS);
    }

    private final LoginProviderRepository repository = mock(LoginProviderRepository.class);
    private final IdentityRepository identities = mock(IdentityRepository.class);
    private final GitProviderRegistry providerRegistry = mock(GitProviderRegistry.class);
    private final LoginProviderClientRegistrationRepository registrationCache =
            mock(LoginProviderClientRegistrationRepository.class);
    // The real issuer checks; a test stubs the network read.
    private final OidcDiscovery oidcDiscovery = spy(new OidcDiscovery(
            new ScmServerEndpointPolicy(new MockEnvironment(), new ScmEgressProperties(List.of())),
            WebClient.builder(),
            new ObjectMapper()));

    /** The real logger over a mocked writer: a mocked logger would assert nothing about what reaches the ledger. */
    private final AuthEventWriter authEventWriter = mock(AuthEventWriter.class);

    private final AuthEventLogger authEventLogger = new AuthEventLogger(authEventWriter, _ -> null);

    private final PrivacyJournal journal = mock(PrivacyJournal.class);

    /** Sign-in takes every stored provider, unless a test says otherwise. */
    @BeforeEach
    void approveStoredProviders() {
        lenient().when(registrationCache.isApproved(any())).thenReturn(true);
    }

    private LoginProviderService service(Map<String, AuthProperties.LoginProviderSeed> providers) {
        AuthProperties properties = AuthPropertiesFixture.withLoginProviders(providers);
        return new LoginProviderService(
                repository,
                providerRegistry,
                new SignInProviders(repository, identities, registrationCache, properties),
                registrationCache,
                properties,
                authEventLogger,
                new ObjectMapper(),
                new OutlineOriginPolicy(Set.of("https://wiki.example.com", "https://wiki.acme.test")),
                new ScmServerEndpointPolicy(new MockEnvironment(), new ScmEgressProperties(List.of())),
                SECRETS,
                oidcDiscovery,
                mock(PlatformTransactionManager.class),
                journal);
    }

    private LoginProviderService adminService() {
        return service(Map.of());
    }

    private static AuthProperties.LoginProviderSeed githubSeed(String clientId, String secret) {
        return new AuthProperties.LoginProviderSeed(LoginProvider.ProviderType.GITHUB, "", clientId, secret, "", false);
    }

    private static AuthProperties.LoginProviderSeed gitlabSeed(
            String clientId, String secret, String baseUrl, String displayName) {
        return new AuthProperties.LoginProviderSeed(
                LoginProvider.ProviderType.GITLAB, baseUrl, clientId, secret, displayName, false);
    }

    private static AuthProperties.LoginProviderSeed outlineSeed(String clientId, String secret, String baseUrl) {
        return new AuthProperties.LoginProviderSeed(
                LoginProvider.ProviderType.OUTLINE, baseUrl, clientId, secret, "Team Wiki", false);
    }

    private static LoginProviderService.Draft gitlabDraft(
            String registrationId, String baseUrl, @Nullable String scopes) {
        return new LoginProviderService.Draft(
                registrationId,
                LoginProvider.ProviderType.GITLAB,
                "Self-hosted GitLab",
                baseUrl,
                "client-id",
                "client-secret",
                scopes,
                null);
    }

    private static LoginProviderService.Draft outlineDraft(
            String registrationId, String baseUrl, @Nullable String scopes) {
        return new LoginProviderService.Draft(
                registrationId,
                LoginProvider.ProviderType.OUTLINE,
                "Team Wiki",
                baseUrl,
                "client-id",
                "client-secret",
                scopes,
                null);
    }

    @Test
    void seedsOnlyTheConfiguredFigmaSlotWithFixedScopes() {
        when(registrationCache.isPinnedSlot(any())).thenAnswer(invocation -> "figma".equals(invocation.getArgument(0)));
        when(registrationCache.pinnedScopes()).thenReturn("current_user:read file_content:read file_versions:read");
        var type = LoginProvider.ProviderType.FIGMA;
        var seed =
                new AuthProperties.LoginProviderSeed(type, "https://figma.example", "client", "secret", "Figma", false);
        var providers = service(Map.of("figma", seed, "another", seed));
        providers.seedFromEnvOnStartup();
        var captor = ArgumentCaptor.forClass(LoginProvider.class);
        verify(repository).save(captor.capture());
        var row = captor.getValue();
        assertThat(row.getRegistrationId()).isEqualTo("figma");
        assertThat(row.getScopes()).isEqualTo("current_user:read file_content:read file_versions:read");
        assertThat(row.isSeededFromEnv()).isTrue();
        assertThat(row.isEnabled()).isTrue();
        assertThatThrownBy(() -> providers.create(new LoginProviderService.Draft(
                        "another", type, "Figma", seed.baseUrl(), "client", "secret", "read", null)))
                .isInstanceOf(ResponseStatusException.class);
        when(repository.findByRegistrationIdForUpdate("figma")).thenReturn(Optional.of(row));
        assertThatThrownBy(() -> providers.update(
                        "figma",
                        new LoginProviderService.Patch(null, "https://other.example", null, null, null, null, null)))
                .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> providers.update(
                        "figma", new LoginProviderService.Patch(null, null, null, null, "write", null, null)))
                .isInstanceOf(ResponseStatusException.class);
        verify(repository, never()).saveAndFlush(any());
    }

    @Test
    void seedsConfiguredGithubWhenAbsent() {
        when(repository.existsByRegistrationId(any())).thenReturn(false);

        service(Map.of("github", githubSeed("client-id", "secret"))).seedFromEnvOnStartup();

        ArgumentCaptor<LoginProvider> captor = ArgumentCaptor.forClass(LoginProvider.class);
        verify(repository).save(captor.capture());
        LoginProvider seeded = captor.getValue();
        assertThat(seeded.getRegistrationId()).isEqualTo("github");
        assertThat(seeded.getType()).isEqualTo(LoginProvider.ProviderType.GITHUB);
        assertThat(seeded.getBaseUrl()).isEqualTo("https://github.com");
        assertThat(seeded.getScopes()).isEqualTo("read:user user:email"); // defaulted by type
        assertThat(seeded.isSeededFromEnv()).isTrue();
        assertThat(seeded.isEnabled()).isTrue();
    }

    @Test
    void seedsSelfHostedGitlabUnderItsDescriptiveRegistrationId() {
        when(repository.existsByRegistrationId(any())).thenReturn(false);
        // The whole point of the map: a self-hosted GitLab keeps a descriptive, stable id (gitlab-lrz),
        // not a forced generic "gitlab" — so several GitLab instances can coexist on one Hephaestus.

        service(Map.of("gitlab-lrz", gitlabSeed("client-id", "secret", "https://gitlab.lrz.de", "GitLab LRZ")))
                .seedFromEnvOnStartup();

        ArgumentCaptor<LoginProvider> captor = ArgumentCaptor.forClass(LoginProvider.class);
        verify(repository).save(captor.capture());
        LoginProvider seeded = captor.getValue();
        assertThat(seeded.getRegistrationId()).isEqualTo("gitlab-lrz");
        assertThat(seeded.getType()).isEqualTo(LoginProvider.ProviderType.GITLAB);
        assertThat(seeded.getBaseUrl()).isEqualTo("https://gitlab.lrz.de");
        assertThat(seeded.getDisplayName()).isEqualTo("GitLab LRZ");
        assertThat(seeded.getScopes()).isEqualTo("read_user"); // OAuth2 (no openid), defaulted by type
        assertThat(seeded.isSeededFromEnv()).isTrue();
        assertThat(seeded.isEnabled()).isTrue();
    }

    @Test
    void refusesSeveralDeploymentSignInMethodsBeforeSavingAny() {
        var providers = service(Map.of(
                "github",
                githubSeed("gh-id", "gh-secret"),
                "gitlab-lrz",
                gitlabSeed("gl-id", "gl-secret", "https://gitlab.lrz.de", "GitLab LRZ")));
        assertThatThrownBy(providers::seedFromEnvOnStartup).isInstanceOf(IllegalStateException.class);
        verify(repository, never()).save(any());
    }

    @Test
    void shouldProtectTheDeploymentSignInMethodFromOrganizationChanges() {
        var method = gitlabProvider("gitlab", "sealed");
        method.setSeededFromEnv(true);
        when(repository.findByRegistrationIdForUpdate("gitlab")).thenReturn(Optional.of(method));
        var providers = adminService();
        var disable = new LoginProviderService.Patch(null, null, null, null, null, false, null);
        assertThatThrownBy(() -> providers.update("gitlab", disable))
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        error -> assertThat(error.getStatusCode().value()).isEqualTo(403));
        assertThatThrownBy(() -> providers.delete("gitlab"))
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        error -> assertThat(error.getStatusCode().value()).isEqualTo(403));
        verify(repository, never()).delete(any());
        assertThat(method.isEnabled()).isTrue();
    }

    @Test
    void skipsSeedWhenAnInstanceWithSameTypeAndBaseUrlAlreadyExists() {
        when(repository.existsByRegistrationId(any())).thenReturn(false);
        // A row for this (type, base_url) already exists (e.g. an admin added it, or a prior id) — the
        // uniqueness guard must skip rather than crash startup on a constraint violation.
        when(repository.existsByTypeAndBaseUrl(
                        LoginProvider.ProviderType.GITLAB, ServerAddress.of("https://gitlab.lrz.de")))
                .thenReturn(true);

        service(Map.of("gitlab-lrz", gitlabSeed("client-id", "secret", "https://gitlab.lrz.de", "GitLab LRZ")))
                .seedFromEnvOnStartup();

        verify(repository, never()).save(any());
    }

    @Test
    void skipsSeedOfInvalidRegistrationId() {
        when(repository.existsByRegistrationId(any())).thenReturn(false);

        service(Map.of("Bad Id!", githubSeed("client-id", "secret"))).seedFromEnvOnStartup();

        verify(repository, never()).save(any());
    }

    @Test
    void doesNotReseedWhenAlreadyPresent() {
        when(repository.existsByRegistrationId(any())).thenReturn(true);

        service(Map.of("github", githubSeed("client-id", "secret"))).seedFromEnvOnStartup();

        verify(repository, never()).save(any());
    }

    @Test
    void skipsUnconfiguredProviders() {
        when(repository.existsByRegistrationId(any())).thenReturn(false);

        service(Map.of("github", githubSeed("", ""), "gitlab", gitlabSeed("", "", "https://gitlab.com", "GitLab")))
                .seedFromEnvOnStartup();

        verify(repository, never()).save(any());
    }

    /**
     * The shipped {@code outline} seed slot is blank on every deployment that does not run a wiki:
     * both {@code OUTLINE_OAUTH_CLIENT_ID} and {@code OUTLINE_OAUTH_BASE_URL} default to empty. The
     * unconfigured gate must fire FIRST — before the id check, the existence probe and, decisively,
     * before {@code resolveBaseUrl}, which 422s on a blank base URL. Asserted structurally: the entry
     * touches the repository not at all.
     */
    @Test
    void skipsTheBlankOutlineSeedSlotBeforeItCanValidateTheBlankBaseUrl() {
        service(Map.of("outline", outlineSeed("", "", ""))).seedFromEnvOnStartup();

        verifyNoInteractions(repository);
    }

    @Test
    void seedsOutlineFromItsBaseUrlWithTheReadScope() {
        when(repository.existsByRegistrationId(any())).thenReturn(false);

        service(Map.of("outline", outlineSeed("client-id", "secret", "https://wiki.acme.test/")))
                .seedFromEnvOnStartup();

        ArgumentCaptor<LoginProvider> captor = ArgumentCaptor.forClass(LoginProvider.class);
        verify(repository).save(captor.capture());
        LoginProvider seeded = captor.getValue();
        assertThat(seeded.getRegistrationId()).isEqualTo("outline");
        assertThat(seeded.getType()).isEqualTo(LoginProvider.ProviderType.OUTLINE);
        assertThat(seeded.getBaseUrl()).isEqualTo("https://wiki.acme.test");
        assertThat(seeded.getScopes()).isEqualTo("read"); // pinned by type — never 'openid' (Outline is not OIDC)
        assertThat(seeded.isSeededFromEnv()).isTrue();
    }

    /**
     * Half-configured (a client id but no base URL): {@code resolveBaseUrl} 422s, and the seeder must
     * absorb that into a skip. A credentialed-but-URL-less Outline slot cannot crash startup.
     */
    @Test
    void skipsOutlineSeedWithAClientIdButNoBaseUrl() {
        when(repository.existsByRegistrationId(any())).thenReturn(false);

        service(Map.of("outline", outlineSeed("client-id", "secret", ""))).seedFromEnvOnStartup();

        verify(repository, never()).save(any());
    }

    /**
     * A half-configured slot (client id exported, secret forgotten) must NOT seed. Seeding it would offer an
     * ENABLED provider whose every OAuth exchange 401s at the token endpoint with an opaque IdP error. This is
     * a per-slot property of the seed, so it holds for all four provider types — not just Outline.
     */
    @ParameterizedTest
    @EnumSource(LoginProvider.ProviderType.class)
    void skipsSeedWithAClientIdButNoClientSecret(LoginProvider.ProviderType type) {
        service(Map.of(
                        "provider",
                        new AuthProperties.LoginProviderSeed(
                                type, "https://host.example.com", "client-id", "", "", false)))
                .seedFromEnvOnStartup();

        verifyNoInteractions(repository);
    }

    @ParameterizedTest
    @EnumSource(LoginProvider.ProviderType.class)
    void skipsSeedWithAClientSecretButNoClientId(LoginProvider.ProviderType type) {
        service(Map.of(
                        "provider",
                        new AuthProperties.LoginProviderSeed(
                                type, "https://host.example.com", "  ", "secret", "", false)))
                .seedFromEnvOnStartup();

        verifyNoInteractions(repository);
    }

    @Test
    void createSelfHostedGitlabDefaultsScopesAndEvictsCache() {
        when(repository.existsByRegistrationId("gitlab-acme")).thenReturn(false);
        when(repository.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));

        LoginProvider created = adminService().create(gitlabDraft("gitlab-acme", "https://gitlab.acme.test/", null));

        assertThat(created.getType()).isEqualTo(LoginProvider.ProviderType.GITLAB);
        assertThat(created.getBaseUrl()).isEqualTo("https://gitlab.acme.test"); // trailing slash stripped
        assertThat(created.getScopes()).isEqualTo("read_user"); // defaulted by type (OAuth2, no openid)
        assertThat(created.isSeededFromEnv()).isFalse();
        verify(registrationCache).evict("gitlab-acme");
    }

    private static LoginProviderService.Draft oidcDraft(String issuer, @Nullable String scopes) {
        return new LoginProviderService.Draft(
                "school",
                LoginProvider.ProviderType.OIDC,
                "School Login",
                issuer,
                "client-id",
                "client-secret",
                scopes,
                null);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "http://login.example.org/realms/school",
                "https://127.0.0.1/realms/school",
                "https://169.254.169.254/latest",
                "https://login.internal/realms/school",
                "https://login.example.org/realms/school?realm=other",
                "https://user:secret@login.example.org/realms/school"
            })
    void shouldRefuseAnOidcIssuerThatIsNotAPublicHttpsUrlWithoutReadingIt(String issuer) {
        assertThatThrownBy(() -> adminService().create(oidcDraft(issuer, null)))
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        refused -> assertThat(refused.getStatusCode().value()).isEqualTo(422));
        verify(oidcDiscovery, never()).refresh(any());
        verify(repository, never()).saveAndFlush(any());
    }

    @Test
    void shouldRefuseAnOidcProviderWhoseDiscoveryDocumentCannotBeUsed() {
        doReturn(new OidcDiscovery.Result(null, "The discovery document names another issuer."))
                .when(oidcDiscovery)
                .refresh("https://login.example.org/realms/school/");

        assertThatThrownBy(() -> adminService().create(oidcDraft("https://login.example.org/realms/school/", null)))
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        refused -> assertThat(refused.getReason())
                                .isEqualTo("The discovery document names another issuer."));
        verify(repository, never()).saveAndFlush(any());
    }

    /** An issuer that cannot be read when a person clicks starts no flow, so Spring never answers with a 500. */
    @Test
    void shouldStartNoSignInThroughAnOidcProviderWhoseIssuerCannotBeReadNow() {
        LoginProvider oidc = new LoginProvider();
        oidc.setRegistrationId("school");
        oidc.setType(LoginProvider.ProviderType.OIDC);
        oidc.setEnabled(true);
        when(repository.findByRegistrationId("school")).thenReturn(Optional.of(oidc));
        when(registrationCache.findByRegistrationId("school")).thenReturn(null);

        assertThat(adminService().findEnabled("school")).isEmpty();
    }

    @Test
    void shouldRefuseOidcScopesWithoutOpenid() {
        doReturn(new OidcDiscovery.Result(
                        new OidcDiscovery.Endpoints(
                                "https://login.example.org/realms/school",
                                "https://login.example.org/auth",
                                "https://login.example.org/token",
                                "https://login.example.org/certs"),
                        ""))
                .when(oidcDiscovery)
                .refresh(any());
        when(repository.saveAndFlush(any())).thenAnswer(saved -> saved.getArgument(0));
        LoginProvider oidc = new LoginProvider();
        oidc.setRegistrationId("school");
        oidc.setType(LoginProvider.ProviderType.OIDC);
        when(repository.findByRegistrationIdForUpdate("school")).thenReturn(Optional.of(oidc));

        assertThatThrownBy(() -> adminService().create(oidcDraft("https://login.example.org/realms/school", "profile")))
                .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> adminService()
                        .update("school", new LoginProviderService.Patch(null, null, null, null, "email", null, null)))
                .isInstanceOf(ResponseStatusException.class);
        verify(repository, never()).saveAndFlush(any());
    }

    @ParameterizedTest
    @EnumSource(LoginProvider.ProviderType.class)
    void shouldKeepTheAddressOfASavedProvider(LoginProvider.ProviderType type) {
        LoginProvider provider = new LoginProvider();
        provider.setRegistrationId("school");
        provider.setType(type);
        provider.setBaseUrl("https://login.example.org");
        provider.setDisplayName("School");
        when(repository.findByRegistrationIdForUpdate("school")).thenReturn(Optional.of(provider));

        assertThatThrownBy(() -> adminService()
                        .update(
                                "school",
                                new LoginProviderService.Patch(
                                        "Other", "https://other.example.org", null, null, null, null, null)))
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        refused -> assertThat(refused.getStatusCode().value()).isEqualTo(422));
        assertThat(provider.getBaseUrl()).isEqualTo("https://login.example.org");
        assertThat(provider.getDisplayName()).isEqualTo("School");
        verify(repository, never()).saveAndFlush(any());
    }

    @ParameterizedTest
    @ValueSource(strings = {"sub", "at_hash", "sid", "name", "nickname", "phone_number", "updated_at"})
    void shouldRefuseAnIdentifierClaimThatTheProviderDoesNotOwnForThePerson(String claim) {
        assertThatIdentifierClaimIsRefused(LoginProvider.ProviderType.OIDC, claim);
    }

    @ParameterizedTest
    @EnumSource(value = LoginProvider.ProviderType.class, mode = EnumSource.Mode.EXCLUDE, names = "OIDC")
    void shouldRefuseAnIdentifierClaimOnAProviderThatIsNotOpenIdConnect(LoginProvider.ProviderType type) {
        assertThatIdentifierClaimIsRefused(type, "uid");
    }

    private void assertThatIdentifierClaimIsRefused(LoginProvider.ProviderType type, String claim) {
        var provider = new LoginProvider();
        provider.setRegistrationId("school");
        provider.setType(type);
        provider.setBaseUrl("https://login.example.org/realms/school");
        when(repository.findByRegistrationIdForUpdate("school")).thenReturn(Optional.of(provider));

        assertThatThrownBy(() -> adminService()
                        .update("school", new LoginProviderService.Patch(null, null, null, null, null, null, claim)))
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        refused -> assertThat(refused.getStatusCode().value()).isEqualTo(422));
        assertThatThrownBy(() -> adminService()
                        .create(new LoginProviderService.Draft(
                                "school-2",
                                type,
                                "School Login",
                                "https://login.example.org/realms/school",
                                "client-id",
                                "client-secret",
                                null,
                                claim)))
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        refused -> assertThat(refused.getStatusCode().value()).isEqualTo(422));
        assertThat(provider.getIdentifierClaim()).isNull();
        verify(repository, never()).saveAndFlush(any());
    }

    @Test
    void shouldRenameAnOidcProviderWithoutTouchingItsIssuer() {
        var provider = new LoginProvider();
        provider.setRegistrationId("school");
        provider.setType(LoginProvider.ProviderType.OIDC);
        provider.setBaseUrl("https://login.example.org/realms/school");
        provider.setDisplayName("School Login");
        when(repository.findByRegistrationIdForUpdate("school")).thenReturn(Optional.of(provider));
        when(repository.saveAndFlush(any())).thenAnswer(saved -> saved.getArgument(0));

        adminService()
                .update("school", new LoginProviderService.Patch("TUM Login", null, null, null, null, null, null));

        assertThat(provider.getDisplayName()).isEqualTo("TUM Login");
        assertThat(provider.getBaseUrl()).isEqualTo("https://login.example.org/realms/school");
    }

    @Test
    void createRejectsDuplicateRegistrationId() {
        when(repository.existsByRegistrationId("gitlab-acme")).thenReturn(true);

        assertThatThrownBy(() -> adminService().create(gitlabDraft("gitlab-acme", "https://gitlab.acme.test", null)))
                .isInstanceOf(ResponseStatusException.class);
        verify(repository, never()).saveAndFlush(any());
    }

    @Test
    void createRejectsGitlabOpenidScope() {
        // openid flips Spring to the OIDC path and 500s the callback (no jwkSetUri) — must be rejected.
        assertThatThrownBy(() -> adminService()
                        .create(gitlabDraft("gitlab-x", "https://gitlab.acme.test", "openid profile read_user")))
                .isInstanceOf(ResponseStatusException.class);
        verify(repository, never()).saveAndFlush(any());
    }

    @Test
    void updateRejectsGitlabOpenidScope() {
        LoginProvider existing = gitlabProvider("gitlab", "sealed");
        when(repository.findByRegistrationIdForUpdate("gitlab")).thenReturn(Optional.of(existing));

        assertThatThrownBy(() -> adminService()
                        .update(
                                "gitlab",
                                new LoginProviderService.Patch(null, null, null, null, "openid read_user", null, null)))
                .isInstanceOf(ResponseStatusException.class);
        verify(repository, never()).saveAndFlush(any());
    }

    @Test
    void createOutlineDefaultsToReadScopeAndValidatesBaseUrl() {
        // OUTLINE mirrors the GITLAB self-hosted shape: per-instance base URL (validated), plain OAuth2
        // with a pinned minimal "read" scope — see LoginProviderService.OUTLINE_SCOPES.
        when(repository.existsByRegistrationId("outline-acme")).thenReturn(false);
        when(repository.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));

        LoginProvider created = adminService().create(outlineDraft("outline-acme", "https://wiki.acme.test/", null));

        assertThat(created.getType()).isEqualTo(LoginProvider.ProviderType.OUTLINE);
        assertThat(created.getBaseUrl()).isEqualTo("https://wiki.acme.test"); // trailing slash stripped
        assertThat(created.getScopes()).isEqualTo("read"); // defaulted by type (plain OAuth2, no openid)
        verify(registrationCache).evict("outline-acme");
    }

    @Test
    void createRejectsOutlineOpenidScope() {
        // Outline is NOT an OIDC provider: openid flips Spring to the OIDC path and 500s the callback
        // (no id_token, no jwkSetUri) — same failure mode the GitLab guard closes.
        assertThatThrownBy(
                        () -> adminService().create(outlineDraft("outline-x", "https://wiki.acme.test", "openid read")))
                .isInstanceOf(ResponseStatusException.class);
        verify(repository, never()).saveAndFlush(any());
    }

    @Test
    void updateRejectsOutlineOpenidScope() {
        LoginProvider existing = outlineProvider("outline", "sealed");
        when(repository.findByRegistrationIdForUpdate("outline")).thenReturn(Optional.of(existing));

        assertThatThrownBy(() -> adminService()
                        .update(
                                "outline",
                                new LoginProviderService.Patch(null, null, null, null, "openid read", null, null)))
                .isInstanceOf(ResponseStatusException.class);
        verify(repository, never()).saveAndFlush(any());
    }

    @Test
    void createRejectsNonHttpsOutlineBaseUrl() {
        // SSRF / HTTPS guard: the Outline base URL takes the same ServerUrlValidator posture as GitLab.
        assertThatThrownBy(() -> adminService().create(outlineDraft("outline-x", "http://wiki.acme.test", null)))
                .isInstanceOf(ResponseStatusException.class);
        verify(repository, never()).saveAndFlush(any());
    }

    @Test
    void createRejectsUnapprovedOutlineOrigin() {
        assertThatThrownBy(() -> adminService().create(outlineDraft("outline-x", "https://wiki.denied.test", null)))
                .isInstanceOf(ResponseStatusException.class);
        verify(repository, never()).saveAndFlush(any());
    }

    @Test
    void createRejectsMalformedRegistrationId() {
        assertThatThrownBy(() -> adminService().create(gitlabDraft("Bad Id!", "https://gitlab.acme.test", null)))
                .isInstanceOf(ResponseStatusException.class);
    }

    @Test
    void disableRefusesWhenItIsTheLastEnabledProvider() {
        LoginProvider only = new LoginProvider();
        only.setRegistrationId("github");
        only.setType(LoginProvider.ProviderType.GITHUB);
        only.setEnabled(true);
        when(repository.findByRegistrationIdForUpdate("github")).thenReturn(Optional.of(only));
        when(repository.findByEnabledTrueOrderByDisplayNameAsc()).thenReturn(List.of(only));

        assertThatThrownBy(() -> adminService()
                        .update("github", new LoginProviderService.Patch(null, null, null, null, null, false, null)))
                .isInstanceOf(ResponseStatusException.class);
        verify(repository, never()).saveAndFlush(any());
    }

    @Test
    void deleteRefusesWhenItIsTheLastEnabledProvider() {
        LoginProvider only = gitlabProvider("gitlab", "sealed");
        when(repository.findByRegistrationIdForUpdate("gitlab")).thenReturn(Optional.of(only));
        when(repository.findByEnabledTrueOrderByDisplayNameAsc()).thenReturn(List.of(only));

        assertThatThrownBy(() -> adminService().delete("gitlab")).isInstanceOf(ResponseStatusException.class);
        verify(repository, never()).delete(any());
        verify(registrationCache, never()).evict(any());
        verifyNoInteractions(journal);
    }

    @Test
    void shouldRecordADeletionByTheInternalIdOnly() {
        LoginProvider deleted = gitlabProvider("gitlab-acme", "sealed");
        when(repository.findByRegistrationIdForUpdate("gitlab-acme")).thenReturn(Optional.of(deleted));
        when(repository.findByEnabledTrueOrderByDisplayNameAsc())
                .thenReturn(List.of(deleted, gitlabProvider("gitlab-other", "sealed")));

        adminService().delete("gitlab-acme");

        verify(journal).record(PrivacyJournalKind.LOGIN_PROVIDER_DELETED, Map.of("loginProviderId", PROVIDER_ID));
    }

    @Test
    void shouldTurnOffTheLastProviderAgainAndNameTheAccountsThatItAloneSignedIn() {
        LoginProvider last = gitlabProvider("gitlab", "sealed");
        when(repository.findById(PROVIDER_ID)).thenReturn(Optional.of(last));
        when(repository.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));
        when(repository.findByEnabledTrueOrderByDisplayNameAsc())
                .thenAnswer(inv -> last.isEnabled() ? List.of(last) : List.of());
        last.setServerId(30L);
        when(identities.findAccountsSigningInOnlyThrough(30L, new Long[0])).thenReturn(List.of(41L));

        assertThat(adminService().turnOffAgain(PROVIDER_ID)).containsExactly(41L);

        assertThat(last.isEnabled()).isFalse();
        verify(registrationCache).evict("gitlab");
        verify(repository, never()).delete(any());
        assertThat(adminService().canSignSomeoneIn()).isFalse();
        verifyNoInteractions(journal);
    }

    @Test
    void shouldClearTheIdentifiersOfAnOidcProviderThatItTurnsOffAgain() {
        LoginProvider oidc = enabledProvider("school", LoginProvider.ProviderType.OIDC);
        oidc.setBaseUrl("https://login.example.org");
        when(repository.findById(PROVIDER_ID)).thenReturn(Optional.of(oidc));
        when(repository.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));
        oidc.setServerId(31L);

        adminService().turnOffAgain(PROVIDER_ID);

        verify(identities).clearOidcIdentifiers(31L);
    }

    /** Nobody signs in through a link-only provider, so turning it off ends no session. */
    @Test
    void shouldNameNoAccountForALinkOnlyProvider() {
        LoginProvider outline = outlineProvider("outline", "sealed");
        when(repository.findById(PROVIDER_ID)).thenReturn(Optional.of(outline));
        when(repository.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));

        assertThat(adminService().turnOffAgain(PROVIDER_ID)).isEmpty();

        assertThat(outline.isEnabled()).isFalse();
        verifyNoInteractions(identities);
    }

    @Test
    void shouldChangeNothingWhenTheRestoreHasNoProviderWithTheDeletedId() {
        assertThat(adminService().turnOffAgain(PROVIDER_ID)).isEmpty();

        verify(repository, never()).saveAndFlush(any());
        verifyNoInteractions(identities);
    }

    /**
     * The lockout guard counts SIGN-IN methods. Slack and Outline are link-only ({@code isLinkOnly()}): they
     * are filtered off the login picker and rejected at flow begin, so they can never sign anyone in. An
     * instance whose only provider is Outline must still be able to delete it.
     */
    @Test
    void deleteAllowsTheLastEnabledProviderWhenItIsLinkOnly() {
        LoginProvider outline = outlineProvider("outline", "sealed");
        when(repository.findByRegistrationIdForUpdate("outline")).thenReturn(Optional.of(outline));
        when(repository.findByEnabledTrueOrderByDisplayNameAsc()).thenReturn(List.of(outline));

        adminService().delete("outline");

        verify(repository).delete(outline);
        verify(registrationCache).evict("outline");
    }

    @Test
    void disableAllowsTheLastEnabledProviderWhenItIsLinkOnly() {
        LoginProvider outline = outlineProvider("outline", "sealed");
        when(repository.findByRegistrationIdForUpdate("outline")).thenReturn(Optional.of(outline));
        when(repository.findByEnabledTrueOrderByDisplayNameAsc()).thenReturn(List.of(outline));
        when(repository.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));

        LoginProvider saved = adminService()
                .update("outline", new LoginProviderService.Patch(null, null, null, null, null, false, null));

        assertThat(saved.isEnabled()).isFalse();
    }

    /**
     * The mirror image: a link-only provider must not PROP UP the count either. With GitHub + Outline enabled,
     * deleting GitHub leaves nobody able to sign in, even though the list of providers is not empty.
     */
    @Test
    void deleteRefusesTheLastSignInProviderEvenWhenALinkOnlyProviderRemains() {
        LoginProvider github = new LoginProvider();
        github.setRegistrationId("github");
        github.setType(LoginProvider.ProviderType.GITHUB);
        github.setEnabled(true);
        LoginProvider outline = outlineProvider("outline", "sealed");
        when(repository.findByRegistrationIdForUpdate("github")).thenReturn(Optional.of(github));
        when(repository.findByEnabledTrueOrderByDisplayNameAsc()).thenReturn(List.of(github, outline));

        assertThatThrownBy(() -> adminService().delete("github")).isInstanceOf(ResponseStatusException.class);
        verify(repository, never()).delete(any());
    }

    private static LoginProvider enabledProvider(String registrationId, LoginProvider.ProviderType type) {
        LoginProvider provider = new LoginProvider();
        provider.setId(PROVIDER_ID);
        provider.setRegistrationId(registrationId);
        provider.setType(type);
        provider.setEnabled(true);
        return provider;
    }

    private static AuthProperties.LoginProviderSeed figmaSeed(boolean allowAccountCreation) {
        return new AuthProperties.LoginProviderSeed(
                LoginProvider.ProviderType.FIGMA,
                "https://figma.example",
                "client",
                "secret",
                "Figma",
                allowAccountCreation);
    }

    private static final String FIGMA_URL = "https://figma.example";

    /** The approved Figma app, enabled, with or without an active account that connected it. */
    private LoginProvider enabledFigma(boolean connectedAccountExists) {
        LoginProvider figma = enabledProvider("figma", LoginProvider.ProviderType.FIGMA);
        figma.setBaseUrl(FIGMA_URL);
        when(repository.findByRegistrationIdForUpdate("figma")).thenReturn(Optional.of(figma));
        figma.setServerId(7L);
        when(identities.existsActiveLinkOfActiveAccount(7L)).thenReturn(connectedAccountExists);
        return figma;
    }

    private static LoginProviderService.Patch disable() {
        return new LoginProviderService.Patch(null, null, null, null, null, false, null);
    }

    /** The guard asks whether anybody can still sign in, not whether a first account can be created. */
    @Test
    void shouldRefuseToDisableOrDeleteTheOnlyFigmaProviderWhileAnAccountDependsOnIt() {
        LoginProvider figma = enabledFigma(true);
        when(repository.findByEnabledTrueOrderByDisplayNameAsc()).thenReturn(List.of(figma));
        var service = service(Map.of("figma", figmaSeed(false)));

        assertThatThrownBy(() -> service.update("figma", disable()))
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));
        assertThatThrownBy(() -> service.delete("figma"))
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));
        verify(repository, never()).delete(any());
        verify(repository, never()).saveAndFlush(any());
    }

    @Test
    void shouldAllowDisablingAndDeletingTheOnlyFigmaProviderWhenNoAccountDependsOnIt() {
        LoginProvider figma = enabledFigma(false);
        when(repository.findByEnabledTrueOrderByDisplayNameAsc()).thenReturn(List.of(figma));
        when(repository.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));
        var service = service(Map.of("figma", figmaSeed(false)));

        assertThat(service.update("figma", disable()).isEnabled()).isFalse();
        figma.setEnabled(true);
        service.delete("figma");

        verify(repository).delete(figma);
    }

    @Test
    void shouldRefuseToDeleteTheOnlyFigmaProviderWhileItMayCreateAccounts() {
        LoginProvider figma = enabledFigma(false);
        when(repository.findByEnabledTrueOrderByDisplayNameAsc()).thenReturn(List.of(figma));

        assertThatThrownBy(() -> service(Map.of("figma", figmaSeed(true))).delete("figma"))
                .isInstanceOf(ResponseStatusException.class);
        verify(repository, never()).delete(any());
    }

    @Test
    void shouldRefuseToDisableGitHubWhenFigmaRemainsWithoutCreationOrConnectedAccounts() {
        LoginProvider github = enabledProvider("github", LoginProvider.ProviderType.GITHUB);
        LoginProvider figma = enabledFigma(false);
        when(repository.findByRegistrationIdForUpdate("github")).thenReturn(Optional.of(github));
        when(repository.findByEnabledTrueOrderByDisplayNameAsc()).thenReturn(List.of(figma, github));

        assertThatThrownBy(() -> service(Map.of("figma", figmaSeed(false))).update("github", disable()))
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));
        verify(repository, never()).saveAndFlush(any());
    }

    @Test
    void shouldDeleteGitHubWhenFigmaRemainsAndMayCreateAccounts() {
        LoginProvider github = enabledProvider("github", LoginProvider.ProviderType.GITHUB);
        LoginProvider figma = enabledFigma(false);
        when(repository.findByRegistrationIdForUpdate("github")).thenReturn(Optional.of(github));
        when(repository.findByEnabledTrueOrderByDisplayNameAsc()).thenReturn(List.of(figma, github));

        service(Map.of("figma", figmaSeed(true))).delete("github");

        verify(repository).delete(github);
    }

    @Test
    void shouldDeleteGitHubWhenFigmaRemainsAndAnAccountDependsOnIt() {
        LoginProvider github = enabledProvider("github", LoginProvider.ProviderType.GITHUB);
        LoginProvider figma = enabledFigma(true);
        when(repository.findByRegistrationIdForUpdate("github")).thenReturn(Optional.of(github));
        when(repository.findByEnabledTrueOrderByDisplayNameAsc()).thenReturn(List.of(figma, github));

        service(Map.of("figma", figmaSeed(false))).delete("github");

        verify(repository).delete(github);
    }

    @Test
    void shouldNotCountAFigmaRowThatIsNotTheApprovedApp() {
        LoginProvider github = enabledProvider("github", LoginProvider.ProviderType.GITHUB);
        LoginProvider figma = enabledProvider("figma", LoginProvider.ProviderType.FIGMA);
        when(registrationCache.isApproved(figma)).thenReturn(false);
        when(repository.findByRegistrationIdForUpdate("github")).thenReturn(Optional.of(github));
        when(repository.findByEnabledTrueOrderByDisplayNameAsc()).thenReturn(List.of(figma, github));

        assertThatThrownBy(() -> service(Map.of("figma", figmaSeed(true))).delete("github"))
                .isInstanceOf(ResponseStatusException.class);
    }

    @Test
    void shouldRefuseToDeleteGitHubWhenSignInRefusesTheOtherProvider() {
        LoginProvider github = enabledProvider("github", LoginProvider.ProviderType.GITHUB);
        LoginProvider gitlab = gitlabProvider("gitlab", "sealed");
        when(registrationCache.isApproved(gitlab)).thenReturn(false);
        when(repository.findByRegistrationIdForUpdate("github")).thenReturn(Optional.of(github));
        when(repository.findByEnabledTrueOrderByDisplayNameAsc()).thenReturn(List.of(github, gitlab));
        var service = adminService();

        assertThat(service.listEnabled()).containsExactly(github);
        assertThatThrownBy(() -> service.delete("github"))
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));
        verify(repository, never()).delete(any());
    }

    @Test
    void shouldDeleteGitHubWhenAnOidcProviderStillSignsPeopleIn() {
        LoginProvider github = enabledProvider("github", LoginProvider.ProviderType.GITHUB);
        LoginProvider oidc = enabledProvider("school", LoginProvider.ProviderType.OIDC);
        when(repository.findByRegistrationIdForUpdate("github")).thenReturn(Optional.of(github));
        when(repository.findByEnabledTrueOrderByDisplayNameAsc()).thenReturn(List.of(github, oidc));

        adminService().delete("github");

        verify(repository).delete(github);
    }

    @Test
    void createRejectsNonHttpsGitlabBaseUrl() {
        // SSRF / HTTPS guard: ServerUrlValidator rejects http:// (and loopback/internal) base URLs.
        assertThatThrownBy(() -> adminService().create(gitlabDraft("gitlab-x", "http://gitlab.acme.test", null)))
                .isInstanceOf(ResponseStatusException.class);
        verify(repository, never()).saveAndFlush(any());
    }

    @Test
    void updateLeavesSealedSecretUnchangedWhenPatchSecretIsNullOrBlank() {
        LoginProvider existing = gitlabProvider("gitlab", "sealed-secret");
        when(repository.findByRegistrationIdForUpdate("gitlab")).thenReturn(Optional.of(existing));
        when(repository.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));

        adminService().update("gitlab", new LoginProviderService.Patch("Renamed", null, null, null, null, null, null));
        assertThat(existing.clientSecret(SECRETS)).isEqualTo("sealed-secret"); // null secret → unchanged

        adminService().update("gitlab", new LoginProviderService.Patch(null, null, null, "   ", null, null, null));
        assertThat(existing.clientSecret(SECRETS)).isEqualTo("sealed-secret"); // blank secret → unchanged
    }

    @Test
    void shouldAcceptAnOlderFormThatSendsTheUnchangedGitLabAddress() {
        LoginProvider existing = gitlabProvider("gitlab", "sealed-secret");
        when(repository.findByRegistrationIdForUpdate("gitlab")).thenReturn(Optional.of(existing));
        when(repository.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));

        adminService()
                .update(
                        "gitlab",
                        new LoginProviderService.Patch("Renamed", existing.getBaseUrl(), null, null, null, null, null));

        assertThat(existing.getDisplayName()).isEqualTo("Renamed");
    }

    @Test
    void updateReplacesSecretWhenPatchSecretIsPresent() {
        LoginProvider existing = gitlabProvider("gitlab", "old-secret");
        when(repository.findByRegistrationIdForUpdate("gitlab")).thenReturn(Optional.of(existing));
        when(repository.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));

        adminService()
                .update("gitlab", new LoginProviderService.Patch(null, null, null, "new-secret", null, null, null));
        assertThat(existing.clientSecret(SECRETS)).isEqualTo("new-secret");
    }

    private static LoginProvider outlineProvider(String registrationId, String clientSecret) {
        LoginProvider provider = new LoginProvider();
        provider.setId(PROVIDER_ID);
        provider.setRegistrationId(registrationId);
        provider.setType(LoginProvider.ProviderType.OUTLINE);
        provider.setDisplayName("Team Wiki");
        provider.setBaseUrl("https://wiki.example.com");
        provider.setClientId("client-id");
        provider.replaceClientSecret(clientSecret, SECRETS);
        provider.setScopes("read");
        provider.setEnabled(true);
        return provider;
    }

    @Test
    void adminMutationsLandOnTheAuthEventTrail() {
        when(repository.existsByRegistrationId("gitlab-acme")).thenReturn(false);
        when(repository.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));
        LoginProvider existing = gitlabProvider("gitlab-acme", "sealed");
        when(repository.findByRegistrationIdForUpdate("gitlab-acme")).thenReturn(Optional.of(existing));
        // Two enabled providers, so neither disable nor delete trips the last-provider lockout guard.
        when(repository.findByEnabledTrueOrderByDisplayNameAsc())
                .thenReturn(List.of(existing, gitlabProvider("gitlab-other", "sealed")));
        LoginProviderService service = adminService();

        service.create(gitlabDraft("gitlab-acme", "https://gitlab.acme.test", null));
        service.update("gitlab-acme", new LoginProviderService.Patch(null, null, null, "rotated", null, false, null));
        service.delete("gitlab-acme");

        ArgumentCaptor<AuthEventData> captor = ArgumentCaptor.forClass(AuthEventData.class);
        verify(authEventWriter, times(3)).write(captor.capture());
        assertThat(captor.getAllValues())
                .extracting(AuthEventData::type)
                .containsExactly(
                        AuthEvent.EventType.LOGIN_PROVIDER_CREATED,
                        AuthEvent.EventType.LOGIN_PROVIDER_UPDATED,
                        AuthEvent.EventType.LOGIN_PROVIDER_DELETED);
        assertThat(captor.getAllValues())
                .extracting(AuthEventData::details)
                .allSatisfy(details -> assertThat(details).contains("\"registrationId\":\"gitlab-acme\""));
    }

    @Test
    void updateAuditNamesTheRotatedSecretWithoutRecordingIt() {
        LoginProvider existing = gitlabProvider("gitlab-acme", "old-secret");
        when(repository.findByRegistrationIdForUpdate("gitlab-acme")).thenReturn(Optional.of(existing));
        when(repository.findByEnabledTrueOrderByDisplayNameAsc()).thenReturn(List.of(existing));
        when(repository.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));

        adminService()
                .update(
                        "gitlab-acme",
                        new LoginProviderService.Patch("Renamed", null, null, "super-secret-value", null, null, null));

        ArgumentCaptor<AuthEventData> captor = ArgumentCaptor.forClass(AuthEventData.class);
        verify(authEventWriter).write(captor.capture());
        String details = captor.getValue().details();
        assertThat(details).contains("\"changed\":[\"displayName\",\"clientSecret\"]");
        assertThat(details).doesNotContain("super-secret-value").doesNotContain("old-secret");
    }

    private static LoginProvider gitlabProvider(String registrationId, String clientSecret) {
        LoginProvider provider = new LoginProvider();
        provider.setId(PROVIDER_ID);
        provider.setRegistrationId(registrationId);
        provider.setType(LoginProvider.ProviderType.GITLAB);
        provider.setDisplayName("GitLab");
        provider.setBaseUrl("https://gitlab.example.com");
        provider.setClientId("client-id");
        provider.replaceClientSecret(clientSecret, SECRETS);
        provider.setScopes("read_user");
        provider.setEnabled(true);
        return provider;
    }
}
