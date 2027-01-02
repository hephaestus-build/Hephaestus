package de.tum.cit.aet.hephaestus.context.entities.items.conformance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.verify;

import de.tum.cit.aet.hephaestus.accounts.account.spi.HumanAccount;
import de.tum.cit.aet.hephaestus.accounts.identities.LinkedIntegrationRows;
import de.tum.cit.aet.hephaestus.accounts.identities.provider.LoginProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.provider.LoginProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.AccountIdentityQuery;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.PeopleRegistry;
import de.tum.cit.aet.hephaestus.accounts.signin.auth.AccountService;
import de.tum.cit.aet.hephaestus.accounts.signin.oauth.AccountLinkConflictException;
import de.tum.cit.aet.hephaestus.accounts.signin.oauth.AccountProvisioningService;
import de.tum.cit.aet.hephaestus.accounts.signin.oauth.AuthIntentCookie;
import de.tum.cit.aet.hephaestus.accounts.signin.oauth.LinkOnlyProviderLoginException;
import de.tum.cit.aet.hephaestus.accounts.signin.oauth.LinkedAccountPrincipal;
import de.tum.cit.aet.hephaestus.accounts.signin.oauth.ProviderBinding;
import de.tum.cit.aet.hephaestus.accounts.signin.oauth.ProviderBoundToken;
import de.tum.cit.aet.hephaestus.accounts.signin.provider.FigmaApp;
import de.tum.cit.aet.hephaestus.context.connections.contract.Connections;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.security.SystemSecrets;
import de.tum.cit.aet.hephaestus.testconfig.RealAuthIntegrationTest;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.user.DefaultOAuth2User;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.test.util.AopTestUtils;

/** Start at the authenticated provider principal and check the account that a live interaction can use. */
class IdentityLinkRoleIntegrationTest extends RealAuthIntegrationTest {
    @Autowired
    private LoginProviderRepository registrations;

    @Autowired
    private SystemSecrets secrets;

    @Autowired
    private FigmaApp figma;

    @Autowired
    private ProviderBinding binding;

    @Autowired
    private AccountProvisioningService provisioning;

    @Autowired
    private AccountService accounts;

    @Autowired
    private GitProviderRegistry providers;

    @Autowired
    private PeopleRegistry people;

    @Autowired
    private AccountIdentityQuery links;

    @Autowired
    private LinkedIntegrationRows data;

    @Autowired
    private Connections connections;

    @Test
    void shouldDeleteLinkedRowsEvenWhenTheToolIsDisabled() {
        var kind = IntegrationKind.OUTLINE;
        assertThat(Objects.requireNonNull(connections.tools().get(kind.path())).turnedOn())
                .isFalse();
        long owner = signIn(register(IntegrationKind.GITHUB), user("71"));
        var provider = register(kind);
        var linked = callback(provider, teamMember(kind, "T1"), AuthIntentCookie.Intent.link(owner, null));
        long id = Objects.requireNonNull(linked.linkedIdentityId());
        provider.setEnabled(false);
        registrations.saveAndFlush(provider);

        accounts.unlinkIdentity(owner, id);

        verify(AopTestUtils.<LinkedIntegrationRows>getUltimateTargetObject(data))
                .delete(id);
    }

    @Test
    void shouldRollBackUnlinkWhenAToolCannotDeleteItsData() {
        long owner = signIn(register(IntegrationKind.GITHUB), user("71"));
        var provider = register(IntegrationKind.GITLAB);
        var principal = user("42");
        var key = identity(provider, principal, null);
        var linked = callback(provider, principal, AuthIntentCookie.Intent.link(owner, null));
        long id = Objects.requireNonNull(linked.linkedIdentityId());
        doAnswer(_ -> {
                    assertThat(links.resolveActiveAccountId(key.serverId(), key.subject(), null))
                            .isEmpty();
                    throw new IllegalStateException("Tool cleanup failed");
                })
                .when(AopTestUtils.<LinkedIntegrationRows>getUltimateTargetObject(data))
                .delete(id);

        assertThatThrownBy(() -> accounts.unlinkIdentity(owner, id))
                .hasRootCauseInstanceOf(IllegalStateException.class)
                .hasRootCauseMessage("Tool cleanup failed");

        assertThat(links.resolveActiveAccountId(key.serverId(), key.subject(), null))
                .contains(owner);
    }

    @ParameterizedTest
    @MethodSource("de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind#linked")
    void shouldGrantAccessOnlyToTheVerifiedOwnerWhenLinkingAgainOrReconnecting(IntegrationKind kind) {
        var primary = register(IntegrationKind.GITHUB.equals(kind) ? IntegrationKind.GITLAB : IntegrationKind.GITHUB);
        long owner = signIn(primary, user("71"));
        long other = signIn(primary, user("42"));
        var provider = register(kind);
        OAuth2User principal = switch (kind.name()) {
            case "GITHUB", "GITLAB" -> user("42");
            case "FIGMA" -> new LinkedAccountPrincipal("42", "Member");
            case "SLACK", "OUTLINE" -> teamMember(kind, "T1");
            default -> throw new IllegalArgumentException("No fixture for " + kind);
        };
        var key = identity(
                provider,
                principal,
                IntegrationKind.SLACK.equals(kind) || IntegrationKind.OUTLINE.equals(kind) ? "T1" : null);

        if (!IntegrationKind.FIGMA.equals(kind)) {
            long unclaimed = people.ensureHuman(key, "Member").requireAccountId();
            assertThat(links.resolveAccountId(key.serverId(), key.subject(), key.teamId()))
                    .contains(unclaimed);
        }
        assertThat(links.resolveActiveAccountId(key.serverId(), key.subject(), key.teamId()))
                .isEmpty();
        assertThatThrownBy(() -> callback(provider, principal, AuthIntentCookie.Intent.link(null, null)))
                .isInstanceOf(
                        IntegrationKind.FIGMA.equals(kind)
                                ? LinkOnlyProviderLoginException.class
                                : IllegalStateException.class);

        var intent = AuthIntentCookie.Intent.link(owner, null);
        var linked = callback(provider, principal, intent);
        long linkId = Objects.requireNonNull(linked.linkedIdentityId());
        assertThat(linked.account().getId()).isEqualTo(owner);
        assertThat(callback(provider, principal, intent).identityLinked()).isFalse();
        assertThatThrownBy(() -> callback(provider, principal, AuthIntentCookie.Intent.link(other, null)))
                .isInstanceOf(AccountLinkConflictException.class);
        assertThat(links.resolveActiveAccountId(key.serverId(), key.subject(), key.teamId()))
                .contains(owner);
        switch (kind.name()) {
            case "SLACK", "OUTLINE" ->
                assertThatThrownBy(() -> signIn(provider, principal))
                        .isInstanceOf(LinkOnlyProviderLoginException.class);
            case "GITHUB", "GITLAB", "FIGMA" ->
                assertThat(signIn(provider, principal)).isEqualTo(owner);
            default -> throw new IllegalArgumentException("No fixture for " + kind);
        }

        accounts.unlinkIdentity(owner, linkId);
        assertThat(links.resolveActiveAccountId(key.serverId(), key.subject(), key.teamId()))
                .isEmpty();
        assertThat(links.resolveHolderAccountId(key.serverId(), key.subject(), key.providerTeamId()))
                .contains(owner);
        assertThat(links.resolveActiveAccountId(namespace(primary), "42", null)).contains(other);
        if (IntegrationKind.FIGMA.equals(kind)) {
            assertThatThrownBy(() -> signIn(provider, principal))
                    .isInstanceOfSatisfying(
                            OAuth2AuthenticationException.class,
                            error -> assertThat(error.getError().getErrorCode()).isEqualTo("no_account"));
        } else {
            assertThat(people.ensureHuman(key, "Member"))
                    .isEqualTo(new HumanAccount.Refused(HumanAccount.Refusal.DISABLED, owner));
        }
        assertThat(callback(provider, principal, intent).linkedIdentityId()).isEqualTo(linkId);
        assertThat(links.resolveActiveAccountId(key.serverId(), key.subject(), key.teamId()))
                .contains(owner);
    }

    @ParameterizedTest
    @ValueSource(strings = {"SLACK", "OUTLINE"})
    void shouldRequireTheExactTeamWhenTwoTeamsUseTheSameSubject(IntegrationKind kind) {
        var primary = register(IntegrationKind.GITHUB);
        long first = signIn(primary, user("71"));
        long second = signIn(primary, user("72"));
        var provider = register(kind);
        var intent = AuthIntentCookie.Intent.link(first, null);
        var missingTeam = IntegrationKind.SLACK.equals(kind)
                ? new DefaultOAuth2User(List.of(new SimpleGrantedAuthority("OAUTH2_USER")), Map.of("sub", "U1"), "sub")
                : user("U1");
        assertThatThrownBy(() -> callback(provider, missingTeam, intent))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("team_id");

        var member = teamMember(kind, "T1");
        var key = identity(provider, member, "T1");
        var one = callback(provider, member, intent);
        var two = callback(provider, teamMember(kind, "T2"), AuthIntentCookie.Intent.link(second, null));
        assertThat(two.identityLinked()).isTrue();
        assertThat(links.resolveActiveAccountId(key.serverId(), key.subject(), "T1"))
                .contains(first);
        accounts.unlinkIdentity(first, Objects.requireNonNull(one.linkedIdentityId()));
        assertThat(links.resolveActiveAccountId(key.serverId(), key.subject(), "T1"))
                .isEmpty();
        assertThat(links.resolveActiveAccountId(key.serverId(), key.subject(), "T2"))
                .contains(second);
    }

    @Test
    void shouldClaimOnlyTheExactHostWhenCodeHostsIssueTheSameNativeId() {
        var github = register(IntegrationKind.GITHUB);
        var gitlab = register(IntegrationKind.GITLAB);
        var selfHosted = register(IntegrationKind.GITLAB, "local-lab", "https://gitlab.example.test", "read_user");
        var principal = user("42");
        var local = identity(selfHosted, principal, null);
        long unclaimed = people.ensureHuman(local, "Member").requireAccountId();
        long hub = signIn(github, principal);
        long lab = signIn(gitlab, principal);
        assertThat(hub).isNotEqualTo(lab);
        assertThat(links.resolveActiveAccountId(local.serverId(), "42", null)).isEmpty();
        assertThat(signIn(selfHosted, principal)).isEqualTo(unclaimed);
        assertThat(links.resolveActiveAccountId(local.serverId(), "42", null)).contains(unclaimed);
        assertThat(signIn(github, principal)).isEqualTo(hub);
        assertThat(signIn(gitlab, principal)).isEqualTo(lab);
    }

    private long signIn(LoginProvider provider, OAuth2User principal) {
        return Objects.requireNonNull(callback(provider, principal, AuthIntentCookie.Intent.login(null, null))
                .account()
                .getId());
    }

    private AccountProvisioningService.ProvisionResult callback(
            LoginProvider provider, OAuth2User principal, AuthIntentCookie.Intent intent) {
        String id = provider.getRegistrationId();
        var token = new ProviderBoundToken(principal, principal.getAuthorities(), id, provider.registrationVersion());
        return binding.provision(
                token,
                () -> provisioning.resolveOrProvision(
                        id, Objects.requireNonNull(principal.getName()), principal, intent));
    }

    private PersonIdentity identity(LoginProvider provider, OAuth2User principal, @Nullable String team) {
        return new PersonIdentity(namespace(provider), Objects.requireNonNull(principal.getName()), team);
    }

    private long namespace(LoginProvider provider) {
        return providers.resolveServerId(provider.getType().name(), provider.getBaseUrl());
    }

    private static OAuth2User user(String subject) {
        return new DefaultOAuth2User(
                List.of(new SimpleGrantedAuthority("OAUTH2_USER")),
                Map.of("id", subject, "created_at", "2020-01-01T00:00:00Z"),
                "id");
    }

    private static OAuth2User teamMember(IntegrationKind kind, String team) {
        var authorities = List.of(new SimpleGrantedAuthority("OAUTH2_USER"));
        return IntegrationKind.SLACK.equals(kind)
                ? new DefaultOAuth2User(authorities, Map.of("sub", "U1", "https://slack.com/team_id", team), "sub")
                : new DefaultOAuth2User(authorities, Map.of("id", "U1", "team_id", team), "id");
    }

    private LoginProvider register(IntegrationKind kind) {
        return switch (kind.name()) {
            case "GITHUB" -> register(kind, "github", "https://github.com", "read:user user:email");
            case "GITLAB" -> register(kind, "gitlab", "https://gitlab.com", "read_user");
            case "SLACK" -> register(kind, "slack", "https://slack.com", "openid profile email");
            case "OUTLINE" -> register(kind, "outline", "https://wiki.example.test", "read");
            case "FIGMA" -> {
                var app = figma.registration("https://www.figma.com");
                yield register(kind, app.id(), app.origin(), app.scopes());
            }
            default -> throw new IllegalArgumentException("No fixture for " + kind);
        };
    }

    private LoginProvider register(IntegrationKind kind, String id, String origin, String scopes) {
        var provider = new LoginProvider();
        provider.setType(LoginProvider.ProviderType.valueOf(kind.name()));
        provider.setRegistrationId(id);
        provider.setDisplayName(id);
        provider.setBaseUrl(origin);
        provider.setServerId(namespace(provider));
        provider.setClientId("test-client");
        provider.replaceClientSecret("unused", secrets);
        provider.setScopes(scopes);
        registrations.saveAndFlush(provider);
        return registrations.findByRegistrationId(id).orElseThrow();
    }
}
