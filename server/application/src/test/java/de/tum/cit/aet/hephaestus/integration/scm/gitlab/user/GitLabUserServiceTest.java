package de.tum.cit.aet.hephaestus.integration.scm.gitlab.user;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.integration.scm.domain.user.ErasedScmPeople;
import de.tum.cit.aet.hephaestus.integration.scm.domain.user.UserRepository;
import de.tum.cit.aet.hephaestus.integration.scm.gitlab.common.GitLabProperties;
import de.tum.cit.aet.hephaestus.integration.scm.gitlab.common.GitLabUserLookup;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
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
                mock(UserRepository.class),
                erased,
                mock(GitLabProperties.class),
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
}
