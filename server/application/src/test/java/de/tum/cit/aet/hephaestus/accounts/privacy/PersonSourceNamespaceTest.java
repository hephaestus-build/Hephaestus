package de.tum.cit.aet.hephaestus.accounts.privacy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.integrations.figma.connections.connection.FigmaConfig;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.connection.OutlineConfig;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonSourceNamespace;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class PersonSourceNamespaceTest extends BaseUnitTest {
    @Test
    void shouldRejectAGitLabPathBeforeBindingOrReplacingAConnection() {
        String url = "https://gitlab.example";
        var original = new GitLabConfig(url, 42L, null);
        var connection = new Connection(1L, IntegrationKind.GITLAB, original);
        var equivalent = new GitLabConfig("HTTPS://GitLab.example:443/", 42L, null);
        connection.setConfig(equivalent);

        assertThatThrownBy(() -> new PersonSourceNamespace(IdentityProviderType.GITLAB, url + "/other"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> connection.setConfig(new GitLabConfig(url + "/other", 42L, null)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(connection.getConfig()).isEqualTo(equivalent);
    }

    @Test
    void shouldUseTheFigmaLoginOriginForTheFileConnection() {
        var config = new FigmaConfig(UUID.randomUUID(), "member", false, null);
        assertThat(config.sourceNamespace(IntegrationKind.FIGMA))
                .contains(new PersonSourceNamespace(IdentityProviderType.FIGMA, "https://www.figma.com"));
        assertThat(config.sourceOrigin(IntegrationKind.FIGMA)).contains("https://www.figma.com");
        assertThat(config.configuredUrl()).isNull();
    }

    @Test
    void shouldAdmitNoSourceForAProviderThatConnectsNoWorkspace() {
        for (String provider : List.of("OIDC", "UNKNOWN")) {
            assertThatThrownBy(() -> new PersonSourceNamespace(
                            IdentityProviderType.valueOf(provider), "https://provider.example"))
                    .as(provider)
                    .isInstanceOf(IllegalArgumentException.class);
        }
        assertThatThrownBy(() -> new PersonSourceNamespace(IdentityProviderType.OUTLINE, "not-a-provider-instance"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void shouldAllowEquivalentSourceSpellingButRejectRebindingABoundConnection() {
        var connection =
                new Connection(1L, IntegrationKind.OUTLINE, new OutlineConfig("https://docs.example", "bound"));
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        connection.setConfig(new OutlineConfig("HTTPS://DOCS.EXAMPLE:443/", "bound"));
        assertThatThrownBy(() -> connection.setConfig(new OutlineConfig("https://docs.example/other", "bound")))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> connection.setConfig(new OutlineConfig("https://another.example", "bound")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("cannot change its provider instance");
    }

    @Test
    void shouldLetOnlyADisconnectedOutlineConnectionTakeAnotherAddress() {
        var moved = new OutlineConfig("https://another.example", "team");
        var outline = new Connection(1L, IntegrationKind.OUTLINE, new OutlineConfig("https://docs.example", "team"));
        ConnectionFixtures.reachState(outline, ConnectionState.DISCONNECTED);
        outline.setConfig(moved);
        assertThat(outline.getConfig()).isEqualTo(moved);

        String url = "https://gitlab.example";
        var gitlab = new Connection(1L, IntegrationKind.GITLAB, new GitLabConfig(url, 42L, null));
        ConnectionFixtures.reachState(gitlab, ConnectionState.DISCONNECTED);
        assertThatThrownBy(() -> gitlab.setConfig(new GitLabConfig("https://another.example", 42L, null)))
                .isInstanceOf(IllegalStateException.class);
    }
}
