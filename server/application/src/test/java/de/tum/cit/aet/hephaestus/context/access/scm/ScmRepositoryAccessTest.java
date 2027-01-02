package de.tum.cit.aet.hephaestus.context.access.scm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmRepositoryAccess;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredRepository;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredWorkReader;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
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
        var stored = mock(StoredWorkReader.class);
        var access = new ScmRepositoryAccess(connections, stored, mock());
        var repository = new StoredRepository(3L, 2L, 3L, "owner/repo", null, null);
        var provider = new IdentityProviderLookup.Provider(2L, type, "https://example.test");

        assertThat(catchThrowable(() -> access.authorize(1L, 5L, repository, provider)))
                .asInstanceOf(InstanceOfAssertFactories.type(ItemCaptureException.class))
                .extracting(ItemCaptureException::code)
                .isEqualTo(ItemCaptureCode.ITEM_NOT_VISIBLE);
        verifyNoInteractions(stored, connections);
    }
}
