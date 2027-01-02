package de.tum.cit.aet.hephaestus.operations.installation.configuration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderCatalog;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

class ConfigurationReadinessControllerTest extends BaseUnitTest {
    private final OrganizationJobs organizations = mock(OrganizationJobs.class);
    private final ConfigurationReadinessController controller = new ConfigurationReadinessController(
            new ConfigurationReadinessEvaluator(new MockEnvironment()),
            mock(IdentityProviderCatalog.class),
            organizations);

    @Test
    void shouldAskForASignInProviderInEachOrganization() {
        when(organizations.<Boolean>inActiveOrganizations(any()))
                .thenReturn(List.of(true, false))
                .thenReturn(List.of(true, true));

        assertThat(signInProvider()).isEqualTo(ConfigurationStatus.ACTION_REQUIRED);
        assertThat(signInProvider()).isEqualTo(ConfigurationStatus.SATISFIED);
    }

    private ConfigurationStatus signInProvider() {
        return controller.get().stream()
                .filter(fact -> fact.id().equals("auth.login-provider"))
                .findFirst()
                .orElseThrow()
                .status();
    }
}
