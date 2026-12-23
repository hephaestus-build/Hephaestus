package de.tum.cit.aet.hephaestus.connections.provider.gitlab.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.connections.provider.gitlab.GitLabInstance;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import org.junit.jupiter.api.Test;

class GitLabProviderAvailabilityTest extends BaseUnitTest {

    @Test
    void shouldShowTheOriginAndKeepTheConfiguredAddress() {
        var gitLab = mock(GitLabInstance.class);
        when(gitLab.defaultServerUrl()).thenReturn("https://GitLab.example.org/");
        var availability = new GitLabProviderAvailability(gitLab);

        assertThat(availability.setupUrl()).contains("https://gitlab.example.org");
        assertThat(availability.hintUrl()).contains("https://GitLab.example.org/");
    }
}
