package de.tum.cit.aet.hephaestus.workspaces.addresses;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import org.junit.jupiter.api.Test;

class WorkspaceAddressesTest extends BaseUnitTest {
    @Test
    void shouldAddressAWorkspaceAsAPathOfTheWebApp() {
        assertThat(WorkspaceAddresses.of("https://hephaestus.build/", "ls1intum"))
                .isEqualTo("https://hephaestus.build/w/ls1intum");
    }
}
