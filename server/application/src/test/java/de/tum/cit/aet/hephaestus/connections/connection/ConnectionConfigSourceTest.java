package de.tum.cit.aet.hephaestus.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.AuthMode;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig.AccountLink;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig.CredentialUse;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig.SourceAccess;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class ConnectionConfigSourceTest {

    @Test
    void keepsTheRecordedUrlWhenComparingOrigins() {
        String recorded = "https://GIT.example.test:443/";
        var config = new ConnectionConfig.GitHubPatConfig(null, recorded);

        assertThat(config.sourceNamespace(IntegrationKind.GITHUB).orElseThrow().serverUrl())
                .isEqualTo(recorded);
        assertThat(config.sourceOrigin(IntegrationKind.GITHUB)).contains("https://git.example.test");
    }

    @Test
    void distinguishesATeamOnASharedOriginFromAMemberOnlyIntegration() {
        var slack = new ConnectionConfig.SlackConfig("T1", null, null);

        assertThat(slack.sourceOrigin(IntegrationKind.SLACK)).contains("https://slack.com");
        assertThat(new ConnectionConfig.FigmaConfig().sourceNamespace(IntegrationKind.FIGMA))
                .isEmpty();
    }

    @Test
    void shouldKeepTheScopeButNotTheTokenHistoryWhenGitLabReconnects() {
        var stopped = new ConnectionConfig.GitLabProjectExclusions(Set.of(21L), Map.of());
        String origin = "https://gitlab.example.test";
        var config = new ConnectionConfig.GitLabConfig(
                        origin, 42L, new ConnectionConfig.GitLabTokenMetadata(null, Instant.EPOCH))
                .withProjectExclusions(stopped);

        var expected = new ConnectionConfig.GitLabConfig(origin, 42L, null, stopped);
        assertThat(config.reconnected()).isEqualTo(expected);
    }

    /** One settings type for each way to connect. A new type must be added here with its answers. */
    @Test
    void shouldAnswerForItsToolWhatSharedCodeAsks() {
        var app = new ConnectionConfig.GitHubAppConfig(7L, "org", null);
        var pat = new ConnectionConfig.GitHubPatConfig("org", null);
        var gitlab = new ConnectionConfig.GitLabConfig(
                "https://gitlab.example.test", 42L, new ConnectionConfig.GitLabTokenMetadata(null, Instant.EPOCH));
        var slack = new ConnectionConfig.SlackConfig("T1", "Team", null);
        var outline = new ConnectionConfig.OutlineConfig("https://outline.example.test");
        var figma = new ConnectionConfig.FigmaConfig();
        assertThat(List.of(app, pat, gitlab, slack, outline, figma))
                .hasSameSizeAs(ConnectionConfig.class.getPermittedSubclasses());

        assertThat(app.credentialUse()).isEqualTo(CredentialUse.IDENTITY);
        assertThat(slack.credentialUse()).isEqualTo(CredentialUse.ISSUED);
        assertThat(figma.credentialUse()).isEqualTo(CredentialUse.NONE);
        assertThat(List.of(pat, gitlab, outline))
                .extracting(ConnectionConfig::credentialUse)
                .containsOnly(CredentialUse.PASTED);

        assertThat(app.sourceAccess()).contains(new SourceAccess(AuthMode.INSTALLATION_APP, "https://github.com", 7L));
        assertThat(pat.sourceAccess())
                .contains(new SourceAccess(AuthMode.PERSONAL_ACCESS_TOKEN, "https://github.com", null));
        assertThat(gitlab.sourceAccess())
                .contains(new SourceAccess(AuthMode.PERSONAL_ACCESS_TOKEN, "https://gitlab.example.test", null));
        assertThat(List.of(slack, outline, figma))
                .allMatch(config -> config.sourceAccess().isEmpty());

        assertThat(slack.accountLink("T1")).contains(new AccountLink("https://slack.com", "T1", "Team"));
        assertThat(outline.accountLink("team-id"))
                .contains(new AccountLink("https://outline.example.test", "team-id", null));
        assertThat(List.of(app, pat, gitlab, figma))
                .allMatch(config -> config.accountLink("key").isEmpty());

        assertThat(gitlab.withNewToken().tokenMetadata()).isNull();
        assertThat(slack.withNewToken()).isSameAs(slack);
    }
}
