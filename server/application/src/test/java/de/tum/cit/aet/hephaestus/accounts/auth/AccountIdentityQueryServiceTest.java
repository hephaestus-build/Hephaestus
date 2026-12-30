package de.tum.cit.aet.hephaestus.accounts.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.provider.LoginProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import org.junit.jupiter.api.Test;

class AccountIdentityQueryServiceTest extends BaseUnitTest {
    private final IdentityRepository identities = mock(IdentityRepository.class);
    private final GitProviderRegistry providers = mock(GitProviderRegistry.class);
    private final AccountIdentityQueryService query =
            new AccountIdentityQueryService(identities, mock(LoginProviderRepository.class), providers);

    @Test
    void shouldKeepOneServerPerPersonalLinkWhenTheAccountHasSeveralIdentities() {
        when(identities.findActiveByAccountId(42L))
                .thenReturn(
                        List.of(link(1, 7, ""), link(2, 8, ""), link(3, 7, "team"), link(4, 9, ""), link(5, 7, "")));
        when(providers.providerTypeName(7L)).thenReturn("GITLAB");
        when(providers.providerServerUrl(7L)).thenReturn("https://gitlab.example.com");
        when(providers.providerTypeName(8L)).thenReturn("GITLAB");
        when(providers.providerServerUrl(8L)).thenReturn("https://gitlab.com");
        when(providers.providerTypeName(9L)).thenReturn("GITLAB");
        when(providers.providerServerUrl(9L)).thenReturn(null);

        assertThat(query.linkedServers(42L, IdentityProviderType.GITLAB))
                .containsExactly("https://gitlab.example.com", "https://gitlab.com", "https://gitlab.example.com");
    }

    @Test
    void shouldProveTheExactActiveOwnerForEachSubjectIndependently() {
        var one = new IdentityRepository.ActiveOwner("one", 7L);
        var two = new IdentityRepository.ActiveOwner("two", 8L);
        when(identities.findEnabledOwners(3L, List.of("one", "two", "missing"), "team", Account.Status.ACTIVE))
                .thenReturn(List.of(two, one));
        when(identities.findEnabledOwners(3L, List.of("one"), "team", Account.Status.ACTIVE))
                .thenReturn(List.of(one));

        var owners = query.resolveActiveAccountIds(3L, List.of("one", "two", "one", " ", "missing"), "team");
        assertThat(owners).hasSize(2).containsEntry("one", 7L).containsEntry("two", 8L);
        assertThat(query.resolveActiveAccountId(3L, "one", "team")).contains(owners.get("one"));
        assertThat(query.resolveActiveAccountId(3L, "one", "other")).isEmpty();
        assertThat(query.resolveActiveAccountId(4L, "one", "team")).isEmpty();
        assertThat(query.resolveActiveAccountId(3L, " ", "team")).isEmpty();
    }

    private static Identity link(long id, long providerId, String teamId) {
        var link = new Identity();
        link.setId(id);
        link.setProviderId(providerId);
        link.setProviderUserKey(Long.toString(id));
        link.setProviderTeamId(teamId);
        return link;
    }
}
