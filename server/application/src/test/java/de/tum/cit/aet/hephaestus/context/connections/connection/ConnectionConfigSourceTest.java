package de.tum.cit.aet.hephaestus.context.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.integrations.AuthMode;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionConfig;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionConfig.AccountLink;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionConfig.CredentialUse;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionConfig.SourceAccess;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.connection.GitHubPatConfig;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.connection.OutlineConfig;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.SlackConfig;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonSourceNamespace;
import de.tum.cit.aet.hephaestus.platform.security.ServerAddress;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class ConnectionConfigSourceTest {

    @Test
    void storesTheCanonicalAddressInTheConnectionAndNamespace() {
        String recorded = "https://GIT.example.test:443/";
        var config = new GitHubPatConfig(recorded);

        assertThat(config.sourceNamespace(IntegrationKind.GITHUB).orElseThrow().serverUrl())
                .isEqualTo("https://git.example.test");
        assertThat(config.configuredUrl()).isEqualTo("https://git.example.test");
        assertThat(config.sourceOrigin(IntegrationKind.GITHUB)).contains("https://git.example.test");
    }

    @Test
    void shouldGiveEachStoredKindOfSettingsItsProviderAndAddress() {
        var sources = Map.<ConnectionConfig, PersonSourceNamespace>of(
                new GitHubAppConfig(7L, null),
                        new PersonSourceNamespace(IdentityProviderType.GITHUB, "https://github.com"),
                new GitHubPatConfig(null), new PersonSourceNamespace(IdentityProviderType.GITHUB, "https://github.com"),
                new GitLabConfig("https://gitlab.example.test", 42L, null),
                        new PersonSourceNamespace(IdentityProviderType.GITLAB, "https://gitlab.example.test"),
                new SlackConfig("T1", null, null),
                        new PersonSourceNamespace(IdentityProviderType.SLACK, "https://slack.com"),
                new OutlineConfig("HTTPS://DOCS.EXAMPLE:443/", "team-id"),
                        new PersonSourceNamespace(IdentityProviderType.OUTLINE, "HTTPS://DOCS.EXAMPLE:443/"));

        sources.forEach((config, source) ->
                assertThat(config.sourceNamespace(config.kind())).contains(source));
        assertThat(OutlineConfig.withoutServer(null).sourceNamespace(IntegrationKind.OUTLINE))
                .isEmpty();
    }

    @Test
    void shouldKeepTheScopeButNotTheTokenHistoryWhenGitLabReconnects() {
        String origin = "https://gitlab.example.test";
        var config = new GitLabConfig(origin, 42L, new ConnectionConfig.TokenMetadata(null, Instant.EPOCH, null));

        var expected = new GitLabConfig(origin, 42L, null);
        assertThat(config.reconnected(new GitLabConfig(origin, 42L, null))).isEqualTo(expected);
    }

    @Test
    void shouldRefuseAGitLabConfigWithoutAnInstance() {
        assertThatThrownBy(() -> new GitLabConfig(" ", 1L, null)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void shouldAnswerForItsToolWhatSharedCodeAsks() {
        var app = new GitHubAppConfig(7L, null);
        var pat = new GitHubPatConfig(null);
        var gitlab = new GitLabConfig(
                "https://gitlab.example.test", 42L, new ConnectionConfig.TokenMetadata(null, Instant.EPOCH, null));
        var slack = new SlackConfig("T1", "Team", null);
        var outline = new OutlineConfig("https://outline.example.test", "team-id");

        assertThat(app.credentialUse()).isEqualTo(CredentialUse.IDENTITY);
        assertThat(slack.credentialUse()).isEqualTo(CredentialUse.ISSUED);
        assertThat(List.of(pat, gitlab, outline))
                .extracting(ConnectionConfig::credentialUse)
                .containsOnly(CredentialUse.PASTED);

        assertThat(app.sourceAccess())
                .contains(new SourceAccess(AuthMode.INSTALLATION_APP, ServerAddress.of("https://github.com"), 7L));
        assertThat(pat.sourceAccess())
                .contains(new SourceAccess(AuthMode.ACCESS_TOKEN, ServerAddress.of("https://github.com"), null));
        assertThat(gitlab.sourceAccess())
                .contains(
                        new SourceAccess(AuthMode.ACCESS_TOKEN, ServerAddress.of("https://gitlab.example.test"), null));
        assertThat(List.of(slack, outline))
                .allMatch(config -> config.sourceAccess().isEmpty());

        assertThat(slack.accountLink()).contains(new AccountLink(ServerAddress.of("https://slack.com"), "T1", "Team"));
        assertThat(outline.accountLink())
                .contains(new AccountLink(ServerAddress.of("https://outline.example.test"), "team-id", null));
        assertThat(List.of(app, pat, gitlab))
                .allMatch(config -> config.accountLink().isEmpty());

        assertThat(gitlab.withNewToken().tokenMetadata()).isNull();
        assertThat(slack.withNewToken()).isSameAs(slack);
    }
}
