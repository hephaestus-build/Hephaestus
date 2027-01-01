package de.tum.cit.aet.hephaestus.organizations.workspaces;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationContext;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import org.junit.jupiter.api.Test;

class WorkspaceAddressAdapterTest extends BaseUnitTest {
    @Test
    void shouldKeepAnEmergencyVisitOnTheFirstHost() {
        var addresses = new WorkspaceAddressAdapter("https://first.example/");
        new OrganizationContext(2, "other.example", false).bind().run(() -> {
            assertThat(addresses.of("same")).isEqualTo("https://other.example/w/same");
            assertThat(addresses.of("~42")).isEqualTo("https://first.example/w/~42");
        });
    }

    @Test
    void shouldAddressAWorkspaceAsAPathOfTheWebApp() {
        assertThat(new WorkspaceAddressAdapter("https://hephaestus.build/ ").of("ls1intum"))
                .isEqualTo("https://hephaestus.build/w/ls1intum");
    }
}
