package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.actors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.ErasedScmPeople;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.ProviderUser;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.ProviderUserRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.GitLabSyncProperties;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabUserLookup;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.dto.GitLabWebhookUser;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.Optional;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

@Tag("unit")
class GitLabUserServiceTest extends BaseUnitTest {

    private static final long PROVIDER_ID = 2L;

    /** GitLab's user ID decides whether a profile names an erased person, also when it lists no username (#6206). */
    @Test
    void shouldFindAnErasedPersonByTheirGlobalIdAlone() {
        var erased = mock(ErasedScmPeople.class);
        when(erased.erased(PROVIDER_ID, 90_001L)).thenReturn(true);
        @SuppressWarnings("unchecked")
        var service = new GitLabUserService(
                mock(ProviderUserRepository.class),
                erased,
                mock(IdentityProviderLookup.class),
                mock(GitLabSyncProperties.class),
                mock(ObjectProvider.class),
                mock(ObjectProvider.class));

        assertThat(service.isErased(
                        GitLabUserLookup.of("gid://gitlab/User/90001", null, null, null, null, false), PROVIDER_ID))
                .isTrue();
        assertThat(service.isErased(
                        GitLabUserLookup.of("gid://gitlab/User/90002", null, null, null, null, false), PROVIDER_ID))
                .isFalse();
        assertThat(GitLabUserService.userId(GitLabUserLookup.of(null, "author", null, null, null, false)))
                .isNull();
    }

    /** Only the author of an item gets an erased person's empty row, and it touches no login (#6208). */
    @Test
    void shouldStoreTheEmptyRowOfAnErasedPersonOnlyForAnItemsAuthor() {
        var erased = mock(ErasedScmPeople.class);
        when(erased.erased(PROVIDER_ID, 90_001L)).thenReturn(true);
        var users = mock(ProviderUserRepository.class);
        @SuppressWarnings("unchecked")
        var service = new GitLabUserService(
                users,
                erased,
                mock(IdentityProviderLookup.class),
                mock(GitLabSyncProperties.class),
                mock(ObjectProvider.class),
                mock(ObjectProvider.class));

        assertThat(service.findOrCreateUser(
                        GitLabUserLookup.of("gid://gitlab/User/90001", "author", null, null, null, false), PROVIDER_ID))
                .isNull();
        assertThat(service.findOrCreateReportedUser(90_001L, PROVIDER_ID)).isNull();
        assertThat(service.findOrCreateUser(
                        new GitLabWebhookUser(90_001L, "author", "Author", null, null), PROVIDER_ID))
                .isNull();
        assertThat(service.erasedAuthor(90_002L, PROVIDER_ID)).isNull();
        assertThat(service.erasedAuthor(null, PROVIDER_ID)).isNull();
        verify(users, never()).storeErasedTombstone(anyLong(), anyLong());

        var tombstone = new ProviderUser();
        when(users.findByNativeIdAndServerId(90_001L, PROVIDER_ID)).thenReturn(Optional.of(tombstone));
        assertThat(service.erasedAuthor(90_001L, PROVIDER_ID)).isSameAs(tombstone);

        verify(users).storeErasedTombstone(90_001L, PROVIDER_ID);
        verify(users, never()).tryAcquireLoginLock(anyString(), anyLong());
        verify(users, never()).freeLoginConflicts(anyString(), anyLong(), anyLong());
    }
}
