package de.tum.cit.aet.hephaestus.work.scm.domain.item;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureException;
import org.assertj.core.api.InstanceOfAssertFactories;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class ScmRepositoryAccessTest extends BaseUnitTest {
    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"OIDC", "SLACK"})
    void shouldRefuseNonScmProvidersBeforeLookingUpAConnection(IdentityProviderType type) {
        var connections = mock(ActiveConnections.class);
        var repositories = mock(RepositoryRepository.class);
        var access = new ScmRepositoryAccess(connections, repositories, mock());
        var repository = new Repository();
        repository.setProviderId(2L);
        var provider = new IdentityProviderLookup.Provider(2L, type, "https://example.test");

        assertThat(catchThrowable(() -> access.authorize(1L, 5L, repository, provider)))
                .asInstanceOf(InstanceOfAssertFactories.type(ItemCaptureException.class))
                .extracting(ItemCaptureException::code)
                .isEqualTo(ItemCaptureCode.ITEM_NOT_VISIBLE);
        verifyNoInteractions(repositories, connections);
    }
}
