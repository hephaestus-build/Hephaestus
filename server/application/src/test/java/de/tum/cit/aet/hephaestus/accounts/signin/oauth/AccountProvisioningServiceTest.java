package de.tum.cit.aet.hephaestus.accounts.signin.oauth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.account.event.AccountSecurityChangedEvent;
import de.tum.cit.aet.hephaestus.accounts.account.event.RoleChangedEvent;
import de.tum.cit.aet.hephaestus.accounts.account.spi.HumanAccount;
import de.tum.cit.aet.hephaestus.accounts.identities.auth.PeopleRegistryService;
import de.tum.cit.aet.hephaestus.accounts.identities.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.identities.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.provider.LoginProvider.ProviderType;
import de.tum.cit.aet.hephaestus.accounts.identities.provider.LoginProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.provider.LoginProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.accounts.sessions.auth.AuthPropertiesFixture;
import de.tum.cit.aet.hephaestus.accounts.signin.auth.VerifiedAccountAbsorption;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationContext;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import jakarta.persistence.EntityManager;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.user.DefaultOAuth2User;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * Pins the security-relevant provisioning behavior: verified-email stamping on JIT create, and
 * account-linking that binds to the current account and rejects cross-account collisions.
 */
@Tag("unit")
class AccountProvisioningServiceTest extends BaseUnitTest {

    private static final Instant NOW = Instant.parse("2026-06-01T00:00:00Z");
    private static final long PROVIDER_ID = 5L;

    private AccountRepository accountRepository;
    private IdentityRepository identityRepository;
    private VerifiedEmailResolver verifiedEmailResolver;
    private AccountJitCreator accountJitCreator;
    private AdminBootstrapPolicy adminBootstrapPolicy;
    private LoginProviderRepository loginProviderRepository;
    private GitProviderRegistry gitProviderRegistry;
    private final Removals removals = mock(Removals.class);
    private final PeopleRegistryService people = mock(PeopleRegistryService.class);
    private final VerifiedAccountAbsorption absorption = mock(VerifiedAccountAbsorption.class);
    private AccountProvisioningService service;
    private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);

    @BeforeEach
    void setUp() {
        lenient().when(removals.holdForWrite(any())).thenReturn(true);
        accountRepository = mock(AccountRepository.class);
        lenient().when(accountRepository.lockStatusForUpdate(anyLong())).thenReturn(Optional.of("ACTIVE"));
        identityRepository = mock(IdentityRepository.class);
        gitProviderRegistry = mock(GitProviderRegistry.class);
        verifiedEmailResolver = mock(VerifiedEmailResolver.class);
        lenient()
                .when(verifiedEmailResolver.resolve(any(), any()))
                .thenReturn(new VerifiedEmailResolver.ResolvedEmail(null, false));
        accountJitCreator = mock(AccountJitCreator.class);
        adminBootstrapPolicy = mock(AdminBootstrapPolicy.class);
        loginProviderRepository = mock(LoginProviderRepository.class);
        var githubProvider = new LoginProvider();
        githubProvider.setRegistrationId("github");
        githubProvider.setSeededFromEnv(true);
        githubProvider.setType(LoginProvider.ProviderType.GITHUB);
        githubProvider.setBaseUrl("https://github.com");
        githubProvider.setServerId(PROVIDER_ID);
        lenient().when(loginProviderRepository.findByRegistrationId(any())).thenReturn(Optional.of(githubProvider));
        lenient().when(accountRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        lenient().when(accountJitCreator.create(any(), any())).thenAnswer(inv -> {
            Account created = inv.getArgument(0);
            created.setId(101L);
            return created;
        });
        service = new AccountProvisioningService(
                accountRepository,
                identityRepository,
                gitProviderRegistry,
                loginProviderRepository,
                verifiedEmailResolver,
                accountJitCreator,
                adminBootstrapPolicy,
                Clock.fixed(NOW, ZoneOffset.UTC),
                events,
                removals,
                people,
                absorption,
                AuthPropertiesFixture.defaults(),
                mock(FirstAdministrator.class));
        ReflectionTestUtils.setField(service, "entityManager", mock(EntityManager.class));
    }

    @Test
    void suspensionAllowsOnlyAnExistingSignInAndRefusesAPendingLink() {
        var existing = accountWithId(42L);
        when(identityRepository.findActiveByProviderSubject(PROVIDER_ID, "sub-1", null))
                .thenReturn(Optional.of(linkOn(existing)));
        new OrganizationContext(2, "second.example", false, true).bind().run(() -> {
            var intent = AuthIntentCookie.Intent.login(null, null);
            assertThat(service.resolveOrProvision("github", "sub-1", principal(), intent)
                            .account())
                    .isSameAs(existing);
            assertThatThrownBy(() -> service.resolveOrProvision("github", "new", principal(), intent))
                    .isInstanceOf(OAuth2AuthenticationException.class);
            assertThatThrownBy(() -> service.resolveOrProvision(
                            "github", "new", principal(), AuthIntentCookie.Intent.link(42L, null)))
                    .isInstanceOf(OAuth2AuthenticationException.class);
        });
        verifyNoInteractions(accountJitCreator, people, absorption);
        verify(identityRepository, never()).save(any());
    }

    @Test
    void linkingNewNativeIdentityToDeletingAccountIsRejectedBeforeWriting() {
        // The new native identity takes an unclaimed account of its own; the deleting account must not absorb it.
        when(people.ensureHuman(any(), any())).thenReturn(new HumanAccount.Ensured(52L));
        when(accountRepository.lockStatusForUpdate(42L)).thenReturn(Optional.of("DELETING"));

        assertThatThrownBy(() -> service.resolveOrProvision(
                        "github", "new-native-subject", principal(), AuthIntentCookie.Intent.link(42L, null)))
                .isInstanceOf(OAuth2AuthenticationException.class)
                .isInstanceOfSatisfying(
                        OAuth2AuthenticationException.class,
                        exception -> assertThat(exception.getError().getErrorCode())
                                .isEqualTo("identity_processing_suppressed"));

        verify(identityRepository, never()).save(any());
        verify(accountRepository, never()).findById(anyLong());
        verify(accountJitCreator, never()).create(any(), any());
    }

    @Test
    void slackLoginMode_rejectedBecauseSlackIsLinkOnly() {
        useSlackProvider();

        assertThatThrownBy(() -> service.resolveOrProvision(
                        "slack", "U123", principal(), AuthIntentCookie.Intent.login(null, null)))
                .isInstanceOf(LinkOnlyProviderLoginException.class);

        verify(accountJitCreator, never()).create(any(), any());
        verify(identityRepository, never()).save(any());
    }

    @Test
    void slackLink_withoutTeamId_failsClosed() {
        useSlackProvider();

        assertThatThrownBy(() -> service.resolveOrProvision(
                        "slack", "U123", principal(), AuthIntentCookie.Intent.link(42L, null)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("team_id");

        verify(identityRepository, never()).save(any());
    }

    @Test
    void outlineLoginMode_rejectedBecauseOutlineIsLinkOnly() {
        useOutlineProvider();

        assertThatThrownBy(() -> service.resolveOrProvision(
                        "outline", "0aa1bb2c-user", principal(), AuthIntentCookie.Intent.login(null, null)))
                .isInstanceOf(LinkOnlyProviderLoginException.class);

        verify(accountJitCreator, never()).create(any(), any());
        verify(identityRepository, never()).save(any());
    }

    @Test
    void outlineLink_withoutTeamId_failsClosed() {
        // An Outline user UUID is only unique within its team; a null team_id would alias
        // identities
        // across tenants of a shared instance — the guard must fail closed, exactly like Slack.
        useOutlineProvider();

        assertThatThrownBy(() -> service.resolveOrProvision(
                        "outline", "0aa1bb2c-user", principal(), AuthIntentCookie.Intent.link(42L, null)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("team_id");

        verify(identityRepository, never()).save(any());
    }

    @Test
    void outlineLink_withFlatTeamId_bindsToCurrentAccountWithProviderTeamId() {
        useOutlineProvider();
        afterVerifiedClaim("0aa1bb2c-user", "9ff8ee7d-team");
        OAuth2User outlinePrincipal = new DefaultOAuth2User(
                List.of(new SimpleGrantedAuthority("ROLE_USER")),
                Map.of("id", "0aa1bb2c-user", "name", "Ada", "team_id", "9ff8ee7d-team"),
                "id");

        var result = service.resolveOrProvision(
                "outline", "0aa1bb2c-user", outlinePrincipal, AuthIntentCookie.Intent.link(42L, null));

        assertThat(result.account().getId()).isEqualTo(42L);
        assertThat(result.identityLinked()).isTrue();
        ArgumentCaptor<Identity> saved = ArgumentCaptor.forClass(Identity.class);
        verify(identityRepository).save(saved.capture());
        assertThat(saved.getValue().getProviderUserKey()).isEqualTo("0aa1bb2c-user");
        assertThat(saved.getValue().getProviderTeamId()).isEqualTo("9ff8ee7d-team");
        assertThat(saved.getValue().getLinkedVia()).isEqualTo(Identity.LinkedVia.MANUAL);
    }

    @Test
    void shouldNeverConsiderAnOrganizationMethodForInstancePromotion() {
        var provider = new LoginProvider();
        provider.setRegistrationId("github");
        provider.setType(LoginProvider.ProviderType.GITHUB);
        provider.setBaseUrl("https://github.com");
        provider.setServerId(PROVIDER_ID);
        when(loginProviderRepository.findByRegistrationId("github")).thenReturn(Optional.of(provider));
        when(identityRepository.findActiveByProviderSubject(eq(PROVIDER_ID), eq("sub-1"), any()))
                .thenReturn(Optional.empty());
        var result =
                service.resolveOrProvision("github", "sub-1", principal(), AuthIntentCookie.Intent.login(null, null));
        assertThat(result.account().getAppRole()).isEqualTo(Account.AppRole.USER);
        verify(adminBootstrapPolicy, never()).shouldPromote(any(), any(), any());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void jitCreate_whenOnBootstrapAllowlist_promotesToAppAdmin(boolean hadAdministrator) {
        when(identityRepository.findActiveByProviderSubject(eq(PROVIDER_ID), eq("sub-1"), any()))
                .thenReturn(Optional.empty());
        when(verifiedEmailResolver.resolve(eq(ProviderType.GITHUB), any()))
                .thenReturn(new VerifiedEmailResolver.ResolvedEmail("u@v.de", true));
        when(adminBootstrapPolicy.shouldPromote(eq("github"), eq("sub-1"), any()))
                .thenReturn(true);
        when(accountRepository.lockBootstrapAndCheckAdministratorHistory()).thenReturn(hadAdministrator);

        var result =
                service.resolveOrProvision("github", "sub-1", principal(), AuthIntentCookie.Intent.login(null, null));

        assertThat(result.account().getAppRole()).isEqualTo(Account.AppRole.APP_ADMIN);
        assertThat(result.account().isOrganizationAdmin()).isEqualTo(!hadAdministrator);
        assertThat(result.identityLinked())
                .as("a JIT login is not an identity-link")
                .isFalse();
        if (hadAdministrator) {
            var notice = ArgumentCaptor.forClass(RoleChangedEvent.class);
            verify(events).publishEvent(notice.capture());
            assertThat(notice.getValue().accountId()).isEqualTo(result.account().getId());
        } else verify(events, never()).publishEvent(any(RoleChangedEvent.class));
    }

    @Test
    void jitCreate_whenNotOnBootstrapAllowlist_staysUser() {
        when(identityRepository.findActiveByProviderSubject(eq(PROVIDER_ID), eq("sub-1"), any()))
                .thenReturn(Optional.empty());
        when(verifiedEmailResolver.resolve(eq(ProviderType.GITHUB), any()))
                .thenReturn(new VerifiedEmailResolver.ResolvedEmail("u@v.de", true));

        var result =
                service.resolveOrProvision("github", "sub-1", principal(), AuthIntentCookie.Intent.login(null, null));

        assertThat(result.account().getAppRole()).isEqualTo(Account.AppRole.USER);
        verify(events, never()).publishEvent(any(AccountSecurityChangedEvent.class));
        verify(identityRepository, never()).updateOidcIdentifier(anyLong(), any(), anyLong(), any());
    }

    private static OAuth2User principal() {
        return new DefaultOAuth2User(
                List.of(new SimpleGrantedAuthority("ROLE_USER")), Map.of("id", "sub-1", "login", "octocat"), "id");
    }

    private void useSlackProvider() {
        var slackProvider = new LoginProvider();
        slackProvider.setRegistrationId("slack");
        slackProvider.setType(LoginProvider.ProviderType.SLACK);
        slackProvider.setBaseUrl("https://slack.com");
        slackProvider.setServerId(PROVIDER_ID);
        when(loginProviderRepository.findByRegistrationId("slack")).thenReturn(Optional.of(slackProvider));
    }

    private void useOutlineProvider() {
        var outlineProvider = new LoginProvider();
        outlineProvider.setRegistrationId("outline");
        outlineProvider.setType(ProviderType.OUTLINE);
        outlineProvider.setBaseUrl("https://wiki.example.com");
        outlineProvider.setServerId(PROVIDER_ID);
        when(loginProviderRepository.findByRegistrationId("outline")).thenReturn(Optional.of(outlineProvider));
    }

    private static Identity linkOn(Account account) {
        Identity link = new Identity();
        link.setAccount(account);
        link.setServerId(PROVIDER_ID);
        link.setProviderUserKey("sub-1");
        return link;
    }

    private void afterVerifiedClaim(String subject, String team) {
        var identity = linkOn(accountWithId(42L));
        identity.setId(17L);
        identity.setProviderUserKey(subject);
        identity.setProviderTeamId(team);
        when(people.ensureHuman(any(), any())).thenReturn(new HumanAccount.Ensured(52L));
        when(accountRepository.findById(42L)).thenReturn(Optional.of(identity.getAccount()));
        when(identityRepository.findActiveByProviderSubject(eq(PROVIDER_ID), eq(subject), any()))
                .thenReturn(Optional.empty())
                .thenReturn(Optional.of(identity));
    }

    private static Account accountWithId(long id) {
        Account a = new Account("Ada");
        a.setId(id);
        return a;
    }

    @Test
    void jitCreate_verifiedEmail_stampsVerifiedAt() {
        when(identityRepository.findActiveByProviderSubject(eq(PROVIDER_ID), eq("sub-1"), any()))
                .thenReturn(Optional.empty());
        when(verifiedEmailResolver.resolve(eq(ProviderType.GITHUB), any()))
                .thenReturn(new VerifiedEmailResolver.ResolvedEmail("u@v.de", true));

        service.resolveOrProvision("github", "sub-1", principal(), AuthIntentCookie.Intent.login(null, null));

        ArgumentCaptor<Account> saved = ArgumentCaptor.forClass(Account.class);
        verify(accountJitCreator).create(saved.capture(), any());
        assertThat(saved.getValue().getPrimaryEmail()).isEqualTo("u@v.de");
        assertThat(saved.getValue().getPrimaryEmailVerifiedAt()).isEqualTo(NOW);
    }

    @Test
    void jitCreate_unverifiedEmail_leavesVerifiedAtNull() {
        when(identityRepository.findActiveByProviderSubject(eq(PROVIDER_ID), eq("sub-1"), any()))
                .thenReturn(Optional.empty());
        when(verifiedEmailResolver.resolve(eq(ProviderType.GITHUB), any()))
                .thenReturn(new VerifiedEmailResolver.ResolvedEmail("u@v.de", false));

        service.resolveOrProvision("github", "sub-1", principal(), AuthIntentCookie.Intent.login(null, null));

        ArgumentCaptor<Account> saved = ArgumentCaptor.forClass(Account.class);
        verify(accountJitCreator).create(saved.capture(), any());
        assertThat(saved.getValue().getPrimaryEmail()).isEqualTo("u@v.de");
        assertThat(saved.getValue().getPrimaryEmailVerifiedAt()).isNull();
    }

    @Test
    void shouldReuseTheAccountResolvedBySerializedJitCreationWhenRosterClaimWins() {
        Account winner = accountWithId(7L);
        when(identityRepository.findActiveByProviderSubject(eq(PROVIDER_ID), eq("sub-1"), any()))
                .thenReturn(Optional.empty());
        when(verifiedEmailResolver.resolve(eq(ProviderType.GITHUB), any()))
                .thenReturn(new VerifiedEmailResolver.ResolvedEmail("u@v.de", true));
        doReturn(winner).when(accountJitCreator).create(any(), any());

        var result =
                service.resolveOrProvision("github", "sub-1", principal(), AuthIntentCookie.Intent.login(null, null));

        assertThat(result.account().getId()).isEqualTo(7L);
        assertThat(result.identityLinked()).isFalse();
        verify(accountRepository, never()).save(any());
    }

    @Test
    void shouldPropagatePersistenceFailureWithoutInventingAConcurrentWinner() {
        when(identityRepository.findActiveByProviderSubject(eq(PROVIDER_ID), eq("sub-1"), any()))
                .thenReturn(Optional.empty());
        when(verifiedEmailResolver.resolve(eq(ProviderType.GITHUB), any()))
                .thenReturn(new VerifiedEmailResolver.ResolvedEmail("u@v.de", true));
        doThrow(new DataIntegrityViolationException("invalid persisted identity"))
                .when(accountJitCreator)
                .create(any(), any());

        assertThatThrownBy(() -> service.resolveOrProvision(
                        "github", "sub-1", principal(), AuthIntentCookie.Intent.login(null, null)))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("invalid persisted identity");
    }

    @Test
    void shouldUseExactAccountOwnershipWhenTheProviderProfileChanges() {
        existingLink();

        service.resolveOrProvision("github", "777", principal(), AuthIntentCookie.Intent.login(null, null));

        verify(identityRepository).touchLastLogin(31L, NOW);
    }

    @Test
    void returningLoginDoesNotUpdateADeletingAccount() {
        existingLink();
        when(accountRepository.lockStatusForUpdate(9L)).thenReturn(Optional.of("DELETING"));

        assertThatThrownBy(() -> service.resolveOrProvision(
                        "github", "777", principal(), AuthIntentCookie.Intent.login(null, null)))
                .isInstanceOf(OAuth2AuthenticationException.class);

        verify(identityRepository, never()).touchLastLogin(anyLong(), any());
        verify(accountRepository, never()).save(any());
    }

    @Test
    void shouldNotReadProviderMirrorsWhenReturningAnOwnedAccount() {
        existingLink();

        service.resolveOrProvision("github", "777", principal(), AuthIntentCookie.Intent.login(null, null));

        verify(gitProviderRegistry, never()).resolveServerId(any(), any());
        verify(gitProviderRegistry, never()).findServerId(any(), any());
        verify(gitProviderRegistry, never()).actors(any());
        verify(gitProviderRegistry, never()).accountActors(anyLong());
    }

    private Identity existingLink() {
        Account account = new Account("Existing");
        account.setId(9L);
        Identity link = new Identity();
        link.setId(31L);
        link.setAccount(account);
        when(identityRepository.findActiveByProviderSubject(eq(PROVIDER_ID), eq("777"), any()))
                .thenReturn(Optional.of(link));
        return link;
    }

    @Test
    void shouldPersistOnlyTheExactIdentityKeyWhenSignInCreatesAnAccount() {
        when(identityRepository.findActiveByProviderSubject(eq(PROVIDER_ID), eq("777"), any()))
                .thenReturn(Optional.empty());
        when(verifiedEmailResolver.resolve(eq(ProviderType.GITHUB), any()))
                .thenReturn(new VerifiedEmailResolver.ResolvedEmail("u@v.de", true));

        service.resolveOrProvision("github", "777", principal(), AuthIntentCookie.Intent.login(null, null));

        var link = ArgumentCaptor.forClass(Identity.class);
        verify(accountJitCreator).create(any(), link.capture());
    }

    @Test
    void link_bindsToCurrentAccount() {
        afterVerifiedClaim("sub-1", "");

        var result =
                service.resolveOrProvision("github", "sub-1", principal(), AuthIntentCookie.Intent.link(42L, null));

        assertThat(result.account().getId()).isEqualTo(42L);
        assertThat(result.identityLinked())
                .as("attaching a new identity is an identity-link")
                .isTrue();
        ArgumentCaptor<Identity> saved = ArgumentCaptor.forClass(Identity.class);
        verify(identityRepository).save(saved.capture());
        assertThat(saved.getValue().getLinkedVia()).isEqualTo(Identity.LinkedVia.MANUAL);
        assertThat(saved.getValue().getAccount().getId()).isEqualTo(42L);
        verify(events)
                .publishEvent(
                        new AccountSecurityChangedEvent(42L, AccountSecurityChangedEvent.Kind.IDENTITY_LINKED, NOW));
        verify(accountRepository, never()).save(any()); // link attaches, never JIT-creates
    }

    @Test
    void link_rejectsWhenIdentityAlreadyLinkedElsewhere() {
        when(identityRepository.findActiveByProviderSubject(eq(PROVIDER_ID), eq("sub-1"), any()))
                .thenReturn(Optional.of(linkOn(accountWithId(99L))));

        assertThatThrownBy(() -> service.resolveOrProvision(
                        "github", "sub-1", principal(), AuthIntentCookie.Intent.link(42L, null)))
                .isInstanceOf(AccountLinkConflictException.class)
                .hasMessageContaining("already linked to a different account");

        verify(identityRepository, never()).save(any());
    }

    @Test
    void link_idempotentWhenAlreadyLinkedToSameAccount() {
        when(identityRepository.findActiveByProviderSubject(eq(PROVIDER_ID), eq("sub-1"), any()))
                .thenReturn(Optional.of(linkOn(accountWithId(42L))));

        var result =
                service.resolveOrProvision("github", "sub-1", principal(), AuthIntentCookie.Intent.link(42L, null));

        assertThat(result.account().getId()).isEqualTo(42L);
        // Re-affirming an already-linked identity persists NO new link, so it must NOT report a
        // link
        // (the handler would otherwise audit a phantom IDENTITY_LINKED for what is really a login).
        assertThat(result.identityLinked()).isFalse();
        verify(identityRepository).touchLastLogin(any(), any());
        verify(events, never()).publishEvent(any(AccountSecurityChangedEvent.class));
        verify(identityRepository, never()).save(any());
    }

    @Test
    void link_nullBinding_failsClosed() {
        assertThatThrownBy(() -> service.resolveOrProvision(
                        "github", "sub-1", principal(), AuthIntentCookie.Intent.link(null, null)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("authenticated account binding");

        verifyNoInteractions(people, absorption);
        // The key is the only thing that the refusal takes.
        verify(identityRepository).lockOwnership(any(), any(), any());
        verifyNoMoreInteractions(identityRepository);
        verify(accountRepository, never()).save(any());
    }

    @Test
    void erasedFigmaSubjectIsRefusedBeforeTakingOwnership() {
        var provider = new LoginProvider();
        provider.setType(LoginProvider.ProviderType.FIGMA);
        provider.setRegistrationId("figma");
        provider.setBaseUrl("https://figma.example");
        provider.setServerId(PROVIDER_ID);
        when(loginProviderRepository.findByRegistrationId("figma")).thenReturn(Optional.of(provider));
        when(removals.holdForWrite(List.of(new PersonIdentity(PROVIDER_ID, "42", null))))
                .thenReturn(false);
        assertThatThrownBy(() ->
                        service.resolveOrProvision("figma", "42", principal(), AuthIntentCookie.Intent.link(42L, null)))
                .isInstanceOfSatisfying(
                        OAuth2AuthenticationException.class,
                        ex -> assertThat(ex.getError().getErrorCode()).isEqualTo("identity_processing_suppressed"));
        assertThatThrownBy(() ->
                        service.resolveOrProvision("figma", "42", new LinkedAccountPrincipal("42", "Alice"), null))
                .isInstanceOfSatisfying(
                        OAuth2AuthenticationException.class,
                        ex -> assertThat(ex.getError().getErrorCode()).isEqualTo("identity_processing_suppressed"));
        verify(identityRepository, never()).lockOwnership(any(), any(), any());
        verify(identityRepository, never()).save(any());
    }

    @Test
    void erasedProviderIdentity_cannotCreateAnotherAccountOrAttachANewLink() {
        when(removals.holdForWrite(List.of(new PersonIdentity(PROVIDER_ID, "42", null))))
                .thenReturn(false);
        assertThatThrownBy(() -> service.resolveOrProvision("github", "42", mock(OAuth2User.class), null))
                .isInstanceOf(OAuth2AuthenticationException.class);
        verify(accountJitCreator, never()).create(any(), any());
        verify(identityRepository, never()).save(any());
    }

    @ParameterizedTest
    @CsvSource({
        "login, active, missing, accepted",
        "same, active, missing, accepted",
        "different, active, missing, identity_uncertain",
        "login, unclaimed, missing, identity_uncertain",
        "same, unclaimed, missing, identity_uncertain",
        "login, active, malformed, accepted",
        "different, active, malformed, identity_uncertain",
        "login, active, 2026-06-01T00:05:00Z, accepted",
        "login, active, 2026-06-01T00:05:00.000000001Z, identity_uncertain",
        "same, active, 2026-06-01T00:05:01Z, identity_uncertain",
        "different, active, 2026-06-01T00:05:00Z, conflict",
        "login, unclaimed, 2026-05-01T00:00:00Z, accepted"
    })
    void shouldCheckProviderAccountAgeBeforeSigningInOrLinking(
            String mode, String state, String creation, String expected) {
        var owner = state.equals("active") ? new Account("Ada") : Account.unclaimed("Ada");
        owner.setId(42L);
        var stored = linkOn(owner);
        stored.setId(17L);
        stored.setLinkedAt(NOW);
        when(identityRepository.findByExactKey(PROVIDER_ID, "sub-1", "")).thenReturn(List.of(stored));
        if (state.equals("unclaimed") && expected.equals("accepted"))
            when(people.claim(any())).thenReturn(42L);
        var intent = switch (mode) {
            case "same" -> AuthIntentCookie.Intent.link(42L, null);
            case "different" -> AuthIntentCookie.Intent.link(99L, null);
            default -> AuthIntentCookie.Intent.login(null, null);
        };
        var user = creation.equals("missing")
                ? principal()
                : new DefaultOAuth2User(
                        List.of(new SimpleGrantedAuthority("ROLE_USER")),
                        Map.of("id", "sub-1", "created_at", creation),
                        "id");
        switch (expected) {
            case "accepted" ->
                assertThat(service.resolveOrProvision("github", "sub-1", user, intent)
                                .account()
                                .getId())
                        .isEqualTo(42L);
            case "conflict" ->
                assertThatThrownBy(() -> service.resolveOrProvision("github", "sub-1", user, intent))
                        .isInstanceOf(AccountLinkConflictException.class);
            default ->
                assertThatThrownBy(() -> service.resolveOrProvision("github", "sub-1", user, intent))
                        .isInstanceOfSatisfying(
                                OAuth2AuthenticationException.class,
                                e -> assertThat(e.getError().getErrorCode()).isEqualTo(expected));
        }
    }

    @ParameterizedTest
    @CsvSource({
        "BLOCKED, account_blocked",
        "DELETED, identity_processing_suppressed",
        "UNCLAIMED, identity_processing_suppressed",
        "missing, identity_processing_suppressed"
    })
    void shouldUseTheLockedAccountStatusToRefuseSignIn(String status, String code) {
        existingLink();
        when(accountRepository.lockStatusForUpdate(9L))
                .thenReturn(status.equals("missing") ? Optional.empty() : Optional.of(status));
        assertThatThrownBy(() -> service.resolveOrProvision("github", "777", principal(), null))
                .isInstanceOfSatisfying(
                        OAuth2AuthenticationException.class,
                        e -> assertThat(e.getError().getErrorCode()).isEqualTo(code));
        verify(identityRepository, never()).touchLastLogin(any(), any());
    }
}
