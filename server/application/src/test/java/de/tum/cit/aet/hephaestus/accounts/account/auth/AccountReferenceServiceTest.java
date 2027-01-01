package de.tum.cit.aet.hephaestus.accounts.account.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.identities.people.People;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.AccountIdentityQuery;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

class AccountReferenceServiceTest extends BaseUnitTest {
    private final AccountIdentityQuery identities = mock(AccountIdentityQuery.class);
    private final People accounts = mock(People.class);
    private final GitProviderRegistry providers = mock(GitProviderRegistry.class);
    private final Removals removals = mock(Removals.class);
    private final AccountReferenceService references =
            new AccountReferenceService(identities, accounts, providers, removals);

    @Test
    void shouldExposeOnlyIdentityProfilesVisibleInTheRequestedWorkspace() {
        when(accounts.find(42L))
                .thenReturn(
                        Optional.of(new People.AccountView(42L, Account.Status.ACTIVE, "Developer", null, null, true)));
        when(identities.activeLinksForAccount(42L))
                .thenReturn(List.of(
                        new AccountIdentityQuery.IdentityView(1L, 10L, "github-native-key", ""),
                        new AccountIdentityQuery.IdentityView(2L, 20L, "foreign-native-key", "foreign-team")));
        var origin = ProviderReference.Origin.connection(77L, IntegrationKind.GITHUB, null);
        var current = new GitProviderRegistry.IdentityKey(10L, "github-native-key", "");
        when(providers.visibleOrigins(
                        7L,
                        Set.of(
                                current,
                                new GitProviderRegistry.IdentityKey(20L, "foreign-native-key", "foreign-team"))))
                .thenReturn(Map.of(current, origin));
        var key = new GitProviderRegistry.IdentityKey(10L, "github-native-key", "");
        when(providers.profiles(Set.of(key)))
                .thenReturn(Map.of(
                        key,
                        new GitProviderRegistry.IdentityProfile(
                                17L, "developer", "Current mirror name", "avatar", "profile")));

        var reference = references.reference(7L, 42L);

        assertThat(reference.id()).isEqualTo("42");
        assertThat(reference.displayName()).isEqualTo("Developer");
        assertThat(reference.avatarUrl()).isEqualTo("avatar");
        assertThat(reference.identities()).singleElement().satisfies(identity -> {
            var person = (ProviderReference.Visible) identity.reference();
            assertThat(person.origin().provider()).isEqualTo("GITHUB");
            assertThat(person.id()).isEqualTo("17");
            assertThat(person.nativeLabel()).isEqualTo("developer");
            assertThat(person.title()).isEqualTo("Current mirror name");
        });
    }

    @Test
    void shouldKeepUnclaimedAccountIdentityWhenItsVisibleMirrorHasNoProfile() {
        long accountId = 9_007_199_254_740_993L;
        when(accounts.find(accountId))
                .thenReturn(Optional.of(new People.AccountView(
                        accountId, Account.Status.UNCLAIMED, "Roster developer", null, null, true)));
        when(identities.activeLinksForAccount(accountId))
                .thenReturn(List.of(new AccountIdentityQuery.IdentityView(1L, 10L, "unavailable-profile", "")));
        var origin = ProviderReference.Origin.connection(77L, IntegrationKind.GITLAB, null);
        var current = new GitProviderRegistry.IdentityKey(10L, "unavailable-profile", "");
        when(providers.visibleOrigins(7L, Set.of(current))).thenReturn(Map.of(current, origin));

        var reference = references.reference(7L, accountId);

        assertThat(reference.id()).isEqualTo("9007199254740993");
        assertThat(reference.status()).isEqualTo(Account.Status.UNCLAIMED);
        assertThat(reference.avatarUrl()).isNull();
        assertThat(reference.identities()).singleElement().satisfies(identity -> {
            var person = (ProviderReference.Visible) identity.reference();
            assertThat(person.origin().provider()).isEqualTo("GITLAB");
            assertThat(person.id()).isEqualTo("identity:1");
            assertThat(person.nativeLabel()).isNull();
            assertThat(person.title()).isNull();
            assertThat(person.avatarUrl()).isNull();
        });
    }

    @Test
    void shouldResolveOnlyRequestedAccountsInOneBatch() {
        var first = new People.AccountView(41L, Account.Status.ACTIVE, "First", null, null, true);
        var second = new People.AccountView(42L, Account.Status.UNCLAIMED, "Second", null, null, true);
        when(accounts.findAll(List.of(41L, 42L))).thenReturn(Map.of(41L, first, 42L, second));
        when(identities.activeLinksForAccounts(List.of(41L, 42L))).thenReturn(Map.of());
        var page = references.references(7L, List.of(41L, 42L));
        assertThat(page.keySet()).containsExactlyInAnyOrder(41L, 42L);
        assertThat(Objects.requireNonNull(page.get(41L)).displayName()).isEqualTo("First");
        assertThat(Objects.requireNonNull(page.get(42L)).status()).isEqualTo(Account.Status.UNCLAIMED);
    }

    @Test
    void shouldHideTheProfileWhenAnActiveAccountIsSuppressed() {
        when(accounts.find(42L))
                .thenReturn(
                        Optional.of(new People.AccountView(42L, Account.Status.ACTIVE, "Developer", null, null, true)));
        when(removals.removedAccounts(List.of(42L))).thenReturn(Set.of(42L));

        var reference = references.reference(7L, 42L);

        assertThat(reference.id()).isEqualTo("42");
        assertThat(reference.status()).isEqualTo(Account.Status.ACTIVE);
        assertThat(reference.displayName()).isNull();
        assertThat(reference.avatarUrl()).isNull();
        assertThat(reference.identities()).isEmpty();
        verifyNoInteractions(identities, providers);
    }

    @Test
    void shouldReportAccountNotFoundWhenTheAccountDoesNotExist() {
        when(accounts.find(404L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> references.reference(7L, 404L)).isInstanceOf(EntityNotFoundException.class);
    }
}
