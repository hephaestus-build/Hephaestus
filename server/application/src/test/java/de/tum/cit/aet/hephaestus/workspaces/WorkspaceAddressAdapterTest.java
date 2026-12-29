package de.tum.cit.aet.hephaestus.workspaces;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import org.junit.jupiter.api.Test;

class WorkspaceAddressAdapterTest extends BaseUnitTest {
    @Test
    void shouldAddressAWorkspaceAsAPathOfTheWebApp() {
        assertThat(new WorkspaceAddressAdapter("https://hephaestus.build/ ").of("ls1intum"))
                .isEqualTo("https://hephaestus.build/w/ls1intum");
    }
}
