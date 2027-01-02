package de.tum.cit.aet.hephaestus.context.integrations.github.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.platform.security.ServerAddress;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import org.junit.jupiter.api.Test;

class GitHubHeldResourcesTest extends BaseUnitTest {
    private final GitHubHeldResources held = new GitHubHeldResources();

    @Test
    void disconnectMustNeverRequestRemovalOfASharedAppOnGitHub() {
        var config = new GitHubAppConfig(1L, 77L, ServerAddress.of("https://github.example.test/"));

        assertThat(held.of(config, null)).isEmpty();
        assertThat(held.of(new GitHubPatConfig(null), null)).isEmpty();
    }
}
