package de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AiChoice;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.people.People;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.capture.ReviewRepositoryPreparer;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.ProviderUser;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.ProviderUserRepository;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.context.integrations.git.workdir.RepositoryKey;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonCopyIdentity;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentityResolver;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.sql.Connection;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.server.ResponseStatusException;

class ScmCaptureConsentTest extends BaseUnitTest {
    @Test
    void shouldRequireEveryCommitterAndRefuseErasure() {
        var provider = new IdentityProvider(IdentityProviderType.GITLAB, "https://code.example");
        provider.setId(1L);
        var removals = mock(Removals.class);
        var consent = new ScmCaptureConsent(
                mock(PersonIdentityResolver.class), mock(People.class), removals, providers(provider));
        var users = mock(ProviderUserRepository.class);
        var range = mock(ScmRangeAuthors.class);
        var reviewed =
                new ReviewRepositoryPreparer.PreparedReview(new RepositoryKey(2L, 3L), "a".repeat(40), "b".repeat(40));
        var contributors = new ScmCaptureContributors(users, consent, range);
        when(range.of(reviewed))
                .thenReturn(new ScmRangeAuthors.People(Set.of(5L), Set.of(5L), false))
                .thenReturn(new ScmRangeAuthors.People(Set.of(5L), Set.of(5L), true));
        when(users.findAllById(List.of(5L))).thenReturn(List.of(person(provider, 11L)));
        when(removals.isRemoved(1L, "11", null)).thenReturn(false, true);
        assertThat(contributors.changeAuthors(reviewed)).isEmpty();
        assertThat(contributors.changeAuthors(reviewed)).contains(Set.of(new PersonIdentity(1L, "11", null)));
        assertThat(contributors.changeAuthors(reviewed)).isEmpty();
    }

    @Test
    void shouldKeepExactContributorOriginsWhenNativeIdsCoincide() {
        var first = new IdentityProvider(IdentityProviderType.GITLAB, "https://gitlab.example");
        first.setId(1L);
        var second = new IdentityProvider(IdentityProviderType.GITLAB, "https://other.gitlab.example");
        second.setId(2L);
        var providers = mock(IdentityProviderLookup.class);
        when(providers.requireByIds(Set.of(1L, 2L)))
                .thenReturn(Map.of(
                        1L, new IdentityProviderLookup.Provider(1L, first.getType(), first.getServerUrl()),
                        2L, new IdentityProviderLookup.Provider(2L, second.getType(), second.getServerUrl())));
        var consent = new ScmCaptureConsent(
                mock(PersonIdentityResolver.class), mock(People.class), mock(Removals.class), providers);

        var a = person(first, 11);
        var b = person(second, 11);
        var contributors = consent.contributorsFor(List.of(a, b, a));
        assertThat(contributors.apply(a).identity()).isEqualTo(new PersonIdentity(1L, "11", null));
        assertThat(contributors.apply(b).identity()).isEqualTo(new PersonIdentity(2L, "11", null));
        verify(providers).requireByIds(Set.of(1L, 2L));
        verifyNoMoreInteractions(providers);
    }

    @Test
    void shouldRespectTheChoiceOfEachContributor() {
        var identities = mock(PersonIdentityResolver.class);
        var accounts = mock(People.class);
        var removals = mock(Removals.class);
        var provider = new IdentityProvider(IdentityProviderType.GITHUB, "https://github.com");
        provider.setId(1L);
        var author = person(provider, 11);
        var reviewer = person(provider, 22);
        when(identities.accountFor(new PersonIdentity(1L, "11", null))).thenReturn(Optional.of(101L));
        when(identities.accountFor(new PersonIdentity(1L, "22", null))).thenReturn(Optional.of(102L));
        when(accounts.find(101))
                .thenReturn(Optional.of(new People.AccountView(
                        101, Account.Status.ACTIVE, "Author", AiChoice.CLOUD, Instant.now(), true)));
        when(accounts.find(102))
                .thenReturn(Optional.of(new People.AccountView(
                        102, Account.Status.ACTIVE, "Reviewer", AiChoice.NO_AI, Instant.now(), true)));
        var consent = new ScmCaptureConsent(identities, accounts, removals, providers(provider));
        var contributors = consent.contributorsFor(List.of(author, reviewer));
        assertThat(consent.permitsChange(contributors.apply(author))).isTrue();
        assertThat(consent.permitsChange(contributors.apply(reviewer))).isFalse();
    }

    @Test
    void shouldDecideOnceInOneReadOnlySnapshot() {
        var identities = mock(PersonIdentityResolver.class);
        var accounts = mock(People.class);
        var removals = mock(Removals.class);
        var provider = new IdentityProvider(IdentityProviderType.GITHUB, "https://github.com");
        provider.setId(1L);
        var identity = new PersonIdentity(1L, "11", null);
        when(identities.accountFor(identity)).thenReturn(Optional.of(101L));
        when(accounts.find(101))
                .thenReturn(Optional.of(new People.AccountView(
                        101, Account.Status.ACTIVE, "Author", AiChoice.CLOUD, Instant.now(), true)));
        var consent = new ScmCaptureConsent(identities, accounts, removals, providers(provider));
        TransactionSynchronizationManager.initSynchronization();
        TransactionSynchronizationManager.setActualTransactionActive(true);
        TransactionSynchronizationManager.setCurrentTransactionReadOnly(true);
        TransactionSynchronizationManager.setCurrentTransactionIsolationLevel(Connection.TRANSACTION_REPEATABLE_READ);
        try {
            var author = person(provider, 11);
            var contributor = consent.contributorsFor(List.of(author)).apply(author);
            assertThat(consent.permitsChange(contributor)).isTrue();
            assertThat(consent.mayRead(contributor)).isTrue();
        } finally {
            TransactionSynchronizationManager.clear();
        }

        verify(identities, times(1)).accountFor(identity);
    }

    @Test
    void shouldFailWhenContributorProviderIdentityIsUnavailable() {
        var provider = new IdentityProvider(IdentityProviderType.GITHUB, "https://github.com");
        var consent = new ScmCaptureConsent(
                mock(PersonIdentityResolver.class), mock(People.class), mock(Removals.class), providers(provider));

        assertThatThrownBy(() -> consent.contributorsFor(List.of(person(provider, 11))))
                .isInstanceOfSatisfying(
                        ItemCaptureException.class,
                        e -> assertThat(e.code()).isEqualTo(ItemCaptureCode.STORED_RECORD_INVALID));
    }

    @Test
    void shouldWithholdAnUnavailableAccount() {
        var identities = mock(PersonIdentityResolver.class);
        var accounts = mock(People.class);
        var removals = mock(Removals.class);
        var provider = new IdentityProvider(IdentityProviderType.GITHUB, "https://github.com");
        provider.setId(1L);
        when(identities.accountFor(new PersonIdentity(1L, "11", null))).thenReturn(Optional.of(101L));
        when(accounts.find(101))
                .thenReturn(Optional.of(new People.AccountView(
                        101, Account.Status.DELETING, "Author", AiChoice.CLOUD, Instant.now(), true)));
        var consent = new ScmCaptureConsent(identities, accounts, removals, providers(provider));
        var author = person(provider, 11);
        var contributor = consent.contributorsFor(List.of(author)).apply(author);
        assertThat(consent.permitsChange(contributor)).isFalse();
        when(accounts.find(101)).thenReturn(Optional.empty());
        assertThat(consent.permitsChange(contributor)).isFalse();
        when(identities.accountFor(new PersonIdentity(1, "11", null)))
                .thenThrow(new ResponseStatusException(HttpStatus.CONFLICT));
        assertThat(consent.permitsChange(contributor)).isFalse();
    }

    @Test
    void shouldWithholdAnAccountWhoseOtherExactIdentityIsSuppressed() {
        var identities = mock(PersonIdentityResolver.class);
        var accounts = mock(People.class);
        var removals = mock(Removals.class);
        var provider = new IdentityProvider(IdentityProviderType.GITHUB, "https://github.com");
        provider.setId(1L);
        when(identities.accountFor(new PersonIdentity(1L, "11", null))).thenReturn(Optional.of(101L));
        when(accounts.find(101))
                .thenReturn(Optional.of(new People.AccountView(
                        101, Account.Status.ACTIVE, "Author", AiChoice.CLOUD, Instant.now(), true)));
        when(removals.removedAccounts(Set.of(101L))).thenReturn(Set.of(101L));
        var consent = new ScmCaptureConsent(identities, accounts, removals, providers(provider));
        var author = person(provider, 11);
        var contributor = consent.contributorsFor(List.of(author)).apply(author);
        assertThat(consent.permitsChange(contributor)).isFalse();
    }

    @Test
    void shouldCheckARetainedFormerContributorByTheNativeIdentityTheOccasionKept() {
        var identities = mock(PersonIdentityResolver.class);
        var accounts = mock(People.class);
        var removals = mock(Removals.class);
        // No mirror row: the person left the work, and only the occasion still names them.
        var former = new ScmCaptureConsent.Contributor(
                new PersonIdentity(1L, "33", null), new PersonCopyIdentity("GITLAB", 1L, "33", null));
        when(identities.accountFor(former.identity())).thenReturn(Optional.of(103L));
        when(accounts.find(103))
                .thenReturn(Optional.of(new People.AccountView(
                        103, Account.Status.ACTIVE, "Former", AiChoice.CLOUD, Instant.now(), true)));
        var consent = new ScmCaptureConsent(identities, accounts, removals, mock(IdentityProviderLookup.class));

        assertThat(consent.permitsChange(former)).isTrue();

        when(accounts.find(103))
                .thenReturn(Optional.of(new People.AccountView(
                        103, Account.Status.ACTIVE, "Former", AiChoice.NO_AI, Instant.now(), true)));
        assertThat(consent.permitsChange(former)).isFalse();
        when(removals.isRemoved(1L, "33", null)).thenReturn(true);
        assertThat(consent.permitsChange(former)).isFalse();
    }

    private IdentityProviderLookup providers(IdentityProvider provider) {
        var lookup = mock(IdentityProviderLookup.class);
        if (provider.getId() != null) {
            when(lookup.requireByIds(Set.of(1L)))
                    .thenReturn(Map.of(
                            1L, new IdentityProviderLookup.Provider(1L, provider.getType(), provider.getServerUrl())));
        }
        return lookup;
    }

    private ProviderUser person(IdentityProvider provider, long nativeId) {
        var user = new ProviderUser();
        if (provider.getId() != null) user.setServerId(Objects.requireNonNull(provider.getId()));
        user.setNativeId(nativeId);
        user.setLogin("person-" + nativeId);
        user.setType(ProviderUser.Type.USER);
        return user;
    }
}
