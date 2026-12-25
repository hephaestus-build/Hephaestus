package de.tum.cit.aet.hephaestus.work.conformance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.auth.AccountService;
import de.tum.cit.aet.hephaestus.accounts.auth.oauth.AccountLinkConflictException;
import de.tum.cit.aet.hephaestus.accounts.auth.oauth.AccountProvisioningService;
import de.tum.cit.aet.hephaestus.accounts.auth.oauth.AuthIntentCookie;
import de.tum.cit.aet.hephaestus.accounts.auth.oauth.LinkOnlyProviderLoginException;
import de.tum.cit.aet.hephaestus.accounts.auth.oauth.LinkedAccountPrincipal;
import de.tum.cit.aet.hephaestus.accounts.auth.oauth.ProviderBinding;
import de.tum.cit.aet.hephaestus.accounts.auth.oauth.ProviderBoundToken;
import de.tum.cit.aet.hephaestus.accounts.auth.provider.FigmaApp;
import de.tum.cit.aet.hephaestus.accounts.auth.provider.LoginProvider;
import de.tum.cit.aet.hephaestus.accounts.auth.provider.LoginProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountIdentityQuery;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.HumanAccount;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.PeopleRegistry;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.security.SystemSecrets;
import de.tum.cit.aet.hephaestus.testconfig.RealAuthIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.Unique;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.user.DefaultOAuth2User;
import org.springframework.security.oauth2.core.user.OAuth2User;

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

    @ParameterizedTest
    @EnumSource(IntegrationKind.class)
    void shouldGrantAccessOnlyToTheVerifiedOwnerWhenLinkingAgainOrReconnecting(IntegrationKind kind) {
        var primary = register(kind == IntegrationKind.GITHUB ? IntegrationKind.GITLAB : IntegrationKind.GITHUB);
        // The provider of a Figma account is figma.com, which other tests have too.
        String subject = String.valueOf(Unique.id());
        long owner = signIn(primary, user("71"));
        long other = signIn(primary, user(subject));
        var provider = register(kind);
        OAuth2User principal = switch (kind) {
            case GITHUB, GITLAB -> user(subject);
            case FIGMA -> new LinkedAccountPrincipal(subject, "Member");
            case SLACK, OUTLINE -> teamMember(kind, "T1");
        };
        var key = identity(
                provider, principal, kind == IntegrationKind.SLACK || kind == IntegrationKind.OUTLINE ? "T1" : null);

        if (kind != IntegrationKind.FIGMA) {
            long unclaimed = people.ensureHuman(key, "Member").requireAccountId();
            assertThat(links.resolveAccountId(key.providerId(), key.subject(), key.teamId()))
                    .contains(unclaimed);
        }
        assertThat(links.resolveActiveAccountId(key.providerId(), key.subject(), key.teamId()))
                .isEmpty();
        assertThatThrownBy(() -> callback(provider, principal, AuthIntentCookie.Intent.link(null, null)))
                .isInstanceOf(
                        kind == IntegrationKind.FIGMA
                                ? LinkOnlyProviderLoginException.class
                                : IllegalStateException.class);

        var intent = AuthIntentCookie.Intent.link(owner, null);
        var linked = callback(provider, principal, intent);
        long linkId = Objects.requireNonNull(linked.linkedIdentityId());
        assertThat(linked.account().getId()).isEqualTo(owner);
        assertThat(callback(provider, principal, intent).identityLinked()).isFalse();
        assertThatThrownBy(() -> callback(provider, principal, AuthIntentCookie.Intent.link(other, null)))
                .isInstanceOf(AccountLinkConflictException.class);
        assertThat(links.resolveActiveAccountId(key.providerId(), key.subject(), key.teamId()))
                .contains(owner);
        switch (kind) {
            case SLACK, OUTLINE ->
                assertThatThrownBy(() -> signIn(provider, principal))
                        .isInstanceOf(LinkOnlyProviderLoginException.class);
            case GITHUB, GITLAB, FIGMA ->
                assertThat(signIn(provider, principal)).isEqualTo(owner);
        }

        accounts.unlinkIdentity(owner, linkId);
        assertThat(links.resolveActiveAccountId(key.providerId(), key.subject(), key.teamId()))
                .isEmpty();
        assertThat(links.resolveHolderAccountId(key.providerId(), key.subject(), key.providerTeamId()))
                .contains(owner);
        assertThat(links.resolveActiveAccountId(namespace(primary), subject, null))
                .contains(other);
        if (kind == IntegrationKind.FIGMA) {
            assertThatThrownBy(() -> signIn(provider, principal))
                    .isInstanceOfSatisfying(
                            OAuth2AuthenticationException.class,
                            error -> assertThat(error.getError().getErrorCode()).isEqualTo("no_account"));
        } else {
            assertThat(people.ensureHuman(key, "Member"))
                    .isEqualTo(new HumanAccount.Refused(HumanAccount.Refusal.DISABLED, owner));
        }
        assertThat(callback(provider, principal, intent).linkedIdentityId()).isEqualTo(linkId);
        assertThat(links.resolveActiveAccountId(key.providerId(), key.subject(), key.teamId()))
                .contains(owner);
    }

    @ParameterizedTest
    @EnumSource(
            value = IntegrationKind.class,
            names = {"SLACK", "OUTLINE"})
    void shouldRequireTheExactTeamWhenTwoTeamsUseTheSameSubject(IntegrationKind kind) {
        var primary = register(IntegrationKind.GITHUB);
        long first = signIn(primary, user("71"));
        long second = signIn(primary, user("72"));
        var provider = register(kind);
        var intent = AuthIntentCookie.Intent.link(first, null);
        var missingTeam = kind == IntegrationKind.SLACK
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
        assertThat(links.resolveActiveAccountId(key.providerId(), key.subject(), "T1"))
                .contains(first);
        accounts.unlinkIdentity(first, Objects.requireNonNull(one.linkedIdentityId()));
        assertThat(links.resolveActiveAccountId(key.providerId(), key.subject(), "T1"))
                .isEmpty();
        assertThat(links.resolveActiveAccountId(key.providerId(), key.subject(), "T2"))
                .contains(second);
    }

    @Test
    void shouldClaimOnlyTheExactHostWhenCodeHostsIssueTheSameNativeId() {
        var github = register(IntegrationKind.GITHUB);
        var gitlab = register(IntegrationKind.GITLAB);
        var selfHosted = register(IntegrationKind.GITLAB);
        var principal = user("42");
        var local = identity(selfHosted, principal, null);
        long unclaimed = people.ensureHuman(local, "Member").requireAccountId();
        long hub = signIn(github, principal);
        long lab = signIn(gitlab, principal);
        assertThat(hub).isNotEqualTo(lab);
        assertThat(links.resolveActiveAccountId(local.providerId(), "42", null)).isEmpty();
        assertThat(signIn(selfHosted, principal)).isEqualTo(unclaimed);
        assertThat(links.resolveActiveAccountId(local.providerId(), "42", null)).contains(unclaimed);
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
        return providers.resolveProviderId(provider.getType().name(), provider.getBaseUrl());
    }

    private static OAuth2User user(String subject) {
        return new DefaultOAuth2User(
                List.of(new SimpleGrantedAuthority("OAUTH2_USER")),
                Map.of("id", subject, "created_at", "2020-01-01T00:00:00Z"),
                "id");
    }

    private static OAuth2User teamMember(IntegrationKind kind, String team) {
        var authorities = List.of(new SimpleGrantedAuthority("OAUTH2_USER"));
        return kind == IntegrationKind.SLACK
                ? new DefaultOAuth2User(authorities, Map.of("sub", "U1", "https://slack.com/team_id", team), "sub")
                : new DefaultOAuth2User(authorities, Map.of("id", "U1", "team_id", team), "id");
    }

    private LoginProvider register(IntegrationKind kind) {
        return switch (kind) {
            case GITHUB -> registerOwn(kind, "read:user user:email");
            case GITLAB -> registerOwn(kind, "read_user");
            case SLACK -> registerOwn(kind, "openid profile email");
            case OUTLINE -> registerOwn(kind, "read");
            case FIGMA -> {
                removeFigma();
                var app = figma.registration("https://www.figma.com");
                yield register(kind, app.id(), app.origin(), app.scopes());
            }
        };
    }

    /** A provider at an address that no other test has. */
    private LoginProvider registerOwn(IntegrationKind kind, String scopes) {
        String id = Unique.name(kind.name().toLowerCase(Locale.ROOT));
        return register(kind, id, "https://" + id + ".example.test", scopes);
    }

    /** The instance has one Figma app, and its id is fixed: a test takes it from the test before it. */
    @AfterEach
    void removeFigma() {
        registrations.findByRegistrationId(FigmaApp.REGISTRATION_ID).ifPresent(registrations::delete);
    }

    private LoginProvider register(IntegrationKind kind, String id, String origin, String scopes) {
        var provider = new LoginProvider();
        provider.setType(LoginProvider.ProviderType.valueOf(kind.name()));
        provider.setRegistrationId(id);
        provider.setDisplayName(id);
        provider.setBaseUrl(origin);
        provider.setClientId("test-client");
        provider.replaceClientSecret("unused", secrets);
        provider.setScopes(scopes);
        registrations.saveAndFlush(provider);
        return registrations.findByRegistrationId(id).orElseThrow();
    }
}
