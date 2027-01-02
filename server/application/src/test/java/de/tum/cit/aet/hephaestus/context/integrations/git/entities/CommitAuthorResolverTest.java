package de.tum.cit.aet.hephaestus.context.integrations.git.entities;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ErasedScmPeople;
import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ProviderUser;
import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ProviderUserRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.commit.GitHubCommitAddressRules;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;

class CommitAuthorResolverTest extends BaseUnitTest {

    @Mock
    private ProviderUserRepository userRepository;

    @Mock
    private ErasedScmPeople erased;

    private CommitAuthorResolver resolver;

    @BeforeEach
    void setUp() {
        resolver = new CommitAuthorResolver(List.of(new GitHubCommitAddressRules()), userRepository, erased);
    }

    // Helper

    private ProviderUser createUser(Long id) {
        ProviderUser user = new ProviderUser();
        user.setId(id);
        return user;
    }

    // extractNativeIdFromNoreply (static, no mocks needed)

    @Nested
    class ExtractNativeIdFromNoreply {

        @Test
        void shouldExtractTheAccountId() {
            assertThat(GitHubCommitAddressRules.extractNativeIdFromNoreply("12345+username@users.noreply.github.com"))
                    .isEqualTo(12345L);
        }

        @Test
        void shouldBeCaseInsensitiveForDomain() {
            assertThat(GitHubCommitAddressRules.extractNativeIdFromNoreply("12345+user@Users.Noreply.GitHub.com"))
                    .isEqualTo(12345L);
        }

        @Test
        void shouldReturnNullWhenTheAddressHoldsNoAccountId() {
            assertThat(GitHubCommitAddressRules.extractNativeIdFromNoreply("username@users.noreply.github.com"))
                    .isNull();
        }

        @Test
        void shouldReturnNullForRegularEmail() {
            assertThat(GitHubCommitAddressRules.extractNativeIdFromNoreply("1+user@example.com"))
                    .isNull();
        }

        @Test
        void shouldReturnNullForPartialNoreplyMatch() {
            assertThat(GitHubCommitAddressRules.extractNativeIdFromNoreply("1+user@noreply.github.com"))
                    .isNull();
        }

        @Test
        void shouldReturnNullWhenTheIdHasALeadingZero() {
            assertThat(GitHubCommitAddressRules.extractNativeIdFromNoreply("012345+user@users.noreply.github.com"))
                    .isNull();
        }

        @Test
        void shouldReturnNullWhenTheIdCannotBeAnAccountId() {
            assertThat(GitHubCommitAddressRules.extractNativeIdFromNoreply(
                            "99999999999999999999999+user@users.noreply.github.com"))
                    .isNull();
        }
    }

    // resolveByEmail

    @Nested
    class ResolveByEmail {

        private static final Long PROVIDER = 7L;

        @Test
        void shouldReturnNullWhenTheEmailIsNull() {
            assertThat(resolver.resolveByEmail(null, PROVIDER, IdentityProviderType.GITHUB))
                    .isNull();
            verifyNoInteractions(userRepository);
        }

        @Test
        void shouldReturnNullWhenTheEmailIsBlank() {
            assertThat(resolver.resolveByEmail("  ", PROVIDER, IdentityProviderType.GITHUB))
                    .isNull();
            verifyNoInteractions(userRepository);
        }

        @Test
        void shouldReturnTheUserWhenExactlyOneUserHasTheEmail() {
            when(userRepository.findAllByEmailAndServerId("a@example.com", PROVIDER))
                    .thenReturn(List.of(createUser(1L)));

            assertThat(resolver.resolveByEmail("a@example.com", PROVIDER, IdentityProviderType.GITHUB))
                    .isEqualTo(1L);
        }

        @Test
        void shouldReturnNullWhenSeveralUsersHaveTheEmail() {
            when(userRepository.findAllByEmailAndServerId("a@example.com", PROVIDER))
                    .thenReturn(List.of(createUser(1L), createUser(2L)));

            assertThat(resolver.resolveByEmail("a@example.com", PROVIDER, IdentityProviderType.GITHUB))
                    .isNull();
        }

        @Test
        void shouldResolveTheAccountIdWhenTheEmailIsAGitHubNoreplyAddress() {
            String email = "12345+octocat@users.noreply.github.com";
            when(userRepository.findAllByEmailAndServerId(email, PROVIDER)).thenReturn(List.of());
            when(userRepository.findIdByNativeIdAndServerId(12345L, PROVIDER)).thenReturn(Optional.of(3L));

            assertThat(resolver.resolveByEmail(email, PROVIDER, IdentityProviderType.GITHUB))
                    .isEqualTo(3L);
        }

        @Test
        void shouldReturnNullWhenNoUserHasTheEmailAndItIsNoNoreplyAddress() {
            when(userRepository.findAllByEmailAndServerId("ab12cde@mytum.de", PROVIDER))
                    .thenReturn(List.of());

            assertThat(resolver.resolveByEmail("ab12cde@mytum.de", PROVIDER, IdentityProviderType.GITHUB))
                    .isNull();
            verify(userRepository, never()).findIdByNativeIdAndServerId(anyLong(), anyLong());
        }
    }

    @Nested
    class ResolveByLogin {

        @Test
        void shouldReturnNullForNullLogin() {
            Long result = resolver.resolveByLogin(null, null);
            assertThat(result).isNull();
            verifyNoInteractions(userRepository);
        }

        @Test
        void shouldReturnNullForBlankLogin() {
            Long result = resolver.resolveByLogin("  ", null);
            assertThat(result).isNull();
            verifyNoInteractions(userRepository);
        }

        @Test
        void shouldReturnUserIdWhenLoginFound() {
            ProviderUser user = createUser(33L);
            when(userRepository.findByLogin("testuser")).thenReturn(Optional.of(user));

            Long result = resolver.resolveByLogin("testuser", null);

            assertThat(result).isEqualTo(33L);
        }

        @Test
        void shouldReturnNullWhenLoginNotFound() {
            when(userRepository.findByLogin("unknown")).thenReturn(Optional.empty());

            Long result = resolver.resolveByLogin("unknown", null);

            assertThat(result).isNull();
        }
    }

    @Test
    void shouldResolveNoErasedPersonFromTheirNoreplyAddress() {
        when(userRepository.findAllByEmailAndServerId("12345+erased@users.noreply.github.com", 1L))
                .thenReturn(List.of());
        when(erased.erased(1L, 12345L)).thenReturn(true);

        assertThat(resolver.resolveByEmail("12345+erased@users.noreply.github.com", 1L, IdentityProviderType.GITHUB))
                .isNull();
        verify(userRepository, never()).findIdByNativeIdAndServerId(anyLong(), anyLong());
    }
}
