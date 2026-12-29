package de.tum.cit.aet.hephaestus.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import java.lang.reflect.Method;
import org.junit.jupiter.api.Test;

class AccountLoginLookupArchitectureTest extends HephaestusArchitectureTest {

    @Test
    void shouldNotSelectOneWorkspaceByAccountLoginAlone() {
        assertThat(WorkspaceRepository.class.getMethods())
                .as("A GitHub organization and a GitLab group can have the same login")
                .extracting(Method::getName)
                .doesNotContain("findByAccountLoginIgnoreCase");
    }
}
