package de.tum.cit.aet.hephaestus.accounts.privacy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonSourceNamespace;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import java.util.Set;
import org.junit.jupiter.api.Test;

class PersonSourceNamespaceTest extends BaseUnitTest {
    @Test
    void shouldRejectAGitLabPathBeforeBindingOrReplacingAConnection() {
        String url = "https://gitlab.example";
        var original = new ConnectionConfig.GitLabConfig(url, 42L, null, Set.of(), null);
        var connection = new Connection(new Workspace(), IntegrationKind.GITLAB, url, original);
        var equivalent = new ConnectionConfig.GitLabConfig("HTTPS://GitLab.example:443/", 42L, null, Set.of(), null);
        connection.setConfig(equivalent);

        assertThatThrownBy(() -> new PersonSourceNamespace("GITLAB", url + "/other"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> connection.setConfig(
                        new ConnectionConfig.GitLabConfig(url + "/other", 42L, null, Set.of(), null)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(connection.getConfig()).isEqualTo(equivalent);
    }

    @Test
    void shouldNameNoInstanceForASourceThatStoresNoUrlAndPreserveExplicitSourceSpelling() {
        assertThat(PersonSourceNamespace.from("GITHUB", null)).isEmpty();
        assertThat(PersonSourceNamespace.from("GITLAB", null)).isEmpty();
        assertThat(PersonSourceNamespace.from("SLACK", null).orElseThrow().serverUrl())
                .isEqualTo("https://slack.com");
        assertThat(PersonSourceNamespace.from("OUTLINE", null)).isEmpty();
        assertThat(PersonSourceNamespace.from("OUTLINE", "HTTPS://DOCS.EXAMPLE:443/")
                        .orElseThrow()
                        .serverUrl())
                .isEqualTo("HTTPS://DOCS.EXAMPLE:443/");
        assertThatThrownBy(() -> PersonSourceNamespace.from("OUTLINE", "not-a-provider-instance"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void shouldAllowEquivalentSourceSpellingButRejectRebindingABoundConnection() {
        var connection = new Connection(
                new Workspace(),
                IntegrationKind.OUTLINE,
                "bound",
                new ConnectionConfig.OutlineConfig("https://docs.example", null, null, Set.of()));
        connection.setConfig(new ConnectionConfig.OutlineConfig("HTTPS://DOCS.EXAMPLE:443/", null, null, Set.of()));
        assertThatThrownBy(() -> connection.setConfig(
                        new ConnectionConfig.OutlineConfig("https://another.example", null, null, Set.of())))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("cannot change its provider instance");
    }
}
