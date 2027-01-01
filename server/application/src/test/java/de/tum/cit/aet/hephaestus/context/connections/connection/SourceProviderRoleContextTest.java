package de.tum.cit.aet.hephaestus.context.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.accounts.identities.AccountProviderRegistry;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderQuery;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRegistration;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.apps.WorkspaceApps;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.ScmIdentityLookup;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.platform.runtime.RuntimeRole;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

@Tag("unit")
class SourceProviderRoleContextTest {

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldWireSharedSourceConsumersWhenTheServerFlagChanges(boolean server) {
        var runner = new ApplicationContextRunner()
                .withUserConfiguration(
                        IdentityProviderQuery.class,
                        IdentityProviderRegistration.class,
                        SourceProviderNamespaces.class,
                        AccountProviderRegistry.class)
                .withBean(ScmIdentityLookup.class, () -> mock(ScmIdentityLookup.class))
                .withBean(
                        IdentityProviderLookup.WorkspaceSources.class,
                        () -> mock(IdentityProviderLookup.WorkspaceSources.class))
                .withBean(IdentityProviderRepository.class, () -> mock(IdentityProviderRepository.class))
                .withBean(PersonDataCopyFence.class, () -> mock(PersonDataCopyFence.class))
                .withPropertyValues(RuntimeRole.SERVER_PROPERTY + "=" + server);
        if (server) runner = runner.withBean(WorkspaceApps.class, () -> mock(WorkspaceApps.class));
        runner.run(context -> assertThat(context)
                .hasNotFailed()
                .hasSingleBean(IdentityProviderLookup.class)
                .hasSingleBean(IdentityProviderLookup.Registration.class)
                .hasSingleBean(AccountProviderRegistry.class)
                .hasSingleBean(SourceProviderNamespaces.class));
    }
}
