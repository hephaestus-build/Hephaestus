package de.tum.cit.aet.hephaestus.context.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionConfig;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionSettingsType;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.connection.GitHubPatConfig;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.connection.OutlineConfig;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.SlackConfig;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Stream;
import org.hibernate.metamodel.spi.ValueAccess;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

class ConnectionConfigTypeTest extends BaseUnitTest {

    /** The order in which Hibernate numbers the attributes. */
    private static final List<String> COLUMNS = List.of(
            "github_app_id",
            "gitlab_group_id",
            "github_installation_id",
            "app_id",
            "server_url",
            "config",
            "provider_team_id");

    private final ConnectionConfigType type = new ConnectionConfigType(List.of(
            new ConnectionSettingsType(IntegrationKind.FIGMA, "REGISTERED", Registered.class),
            new ConnectionSettingsType(IntegrationKind.GITHUB, "GITHUB_APP", GitHubAppConfig.class),
            new ConnectionSettingsType(IntegrationKind.GITHUB, "GITHUB_PAT", GitHubPatConfig.class),
            new ConnectionSettingsType(IntegrationKind.GITLAB, "GITLAB", GitLabConfig.class),
            new ConnectionSettingsType(IntegrationKind.SLACK, "SLACK", SlackConfig.class),
            new ConnectionSettingsType(IntegrationKind.OUTLINE, "OUTLINE", OutlineConfig.class)));

    private record Registered(UUID oauthAppId) implements ConnectionConfig {
        @Override
        public CredentialUse credentialUse() {
            return CredentialUse.ISSUED;
        }

        @Override
        public IntegrationKind kind() {
            return IntegrationKind.FIGMA;
        }
    }

    @Test
    void shouldBindTheAppInItsColumnOnly() {
        var registered = new Registered(UUID.randomUUID());
        var stored = store(registered);
        assertThat(stored).containsEntry("app_id", registered.oauthAppId());
        assertThat(json(stored)).doesNotContainKey("oauthAppId");
        assertThat(read(stored)).isEqualTo(registered);
        var wrong = store(new GitHubPatConfig("https://github.example.test"));
        wrong.put("app_id", registered.oauthAppId());
        assertThatThrownBy(() -> read(wrong)).isInstanceOf(IllegalStateException.class);
    }

    static Stream<ConnectionConfig> configs() {
        return Stream.of(
                new GitHubAppConfig(42L, 7L, "https://github.example.test"),
                new GitHubAppConfig(42L, null),
                new GitHubPatConfig("https://github.example.test"),
                new GitHubPatConfig("https://github.example.test", 4_000_000_000L),
                new GitLabConfig(
                        "https://gitlab.example.test",
                        4_000_000_000L,
                        new ConnectionConfig.TokenMetadata(
                                LocalDate.of(2027, 1, 1), Instant.parse("2026-10-15T10:00:00Z"), null)),
                new SlackConfig("T42", "Team", 14),
                new SlackConfig(null, null, null),
                new OutlineConfig("https://outline.example.test", "1b9d6bcd-bbfd-4b2d-9b5d-ab8dfbbd4bed"),
                new OutlineConfig(null, null));
    }

    @ParameterizedTest
    @MethodSource("configs")
    void shouldReadBackTheConfigItStored(ConnectionConfig config) {
        assertThat(read(store(config))).isEqualTo(config);
    }

    @ParameterizedTest
    @MethodSource("configs")
    void shouldKeepTheAddressAndTheProviderIdsOutOfTheJson(ConnectionConfig config) {
        assertThat(json(store(config)))
                .containsKey("mode")
                .doesNotContainKeys("type", "serverUrl", "installationId", "appId", "gitlabGroupId", "teamId");
    }

    /** The last release stored the streams of each connection, and nothing read them. */
    @ParameterizedTest
    @MethodSource("configs")
    void shouldReadAStoredConfigThatStillNamesItsStreams(ConnectionConfig config) {
        var stored = store(config);
        json(stored).put("enabledStreams", List.of("issues"));

        assertThat(read(stored)).isEqualTo(config);
        assertThat(json(store(read(stored)))).doesNotContainKey("enabledStreams");
    }

    @Test
    void shouldStoreEachProviderIdInItsOwnColumn() {
        var app = store(new GitHubAppConfig(42L, 7L, null));
        assertThat(app)
                .containsEntry("github_installation_id", 42L)
                .containsEntry("github_app_id", 7L)
                .containsEntry("server_url", "https://github.com")
                .containsEntry("gitlab_group_id", null)
                .containsEntry("provider_team_id", null);
        assertThat(store(new GitLabConfig("https://gitlab.example.test", 9L, null)))
                .containsEntry("gitlab_group_id", 9L)
                .containsEntry("server_url", "https://gitlab.example.test")
                .containsEntry("github_installation_id", null);
        assertThat(store(new SlackConfig("T42", null, null)))
                .containsEntry("provider_team_id", "T42")
                .containsEntry("server_url", null);
        assertThat(store(new OutlineConfig("https://outline.example.test", "team")))
                .containsEntry("provider_team_id", "team")
                .containsEntry("server_url", "https://outline.example.test");
    }

    @Test
    void shouldReadATokenConnectionThatStoredNoAccount() {
        assertThat(store(new GitHubPatConfig("https://github.example.test", 42L))
                        .toString())
                .contains("42");
        assertThat(read(store(new GitHubPatConfig("https://github.example.test")))
                        .tokenAccountId())
                .isNull();
    }

    @Test
    void shouldRefuseAStoredGitHubConnectionWithoutAServerInsteadOfReadingItAsGitHubCom() {
        var stored = store(new GitHubPatConfig("https://github.example.test"));
        stored.put("server_url", null);

        assertThatThrownBy(() -> read(stored)).isInstanceOf(IllegalStateException.class);
    }

    private Map<String, @Nullable Object> store(ConnectionConfig config) {
        Map<String, @Nullable Object> columns = new HashMap<>();
        for (int index = 0; index < COLUMNS.size(); index++) {
            columns.put(COLUMNS.get(index), type.getPropertyValue(config, index));
        }
        return columns;
    }

    private ConnectionConfig read(Map<String, @Nullable Object> columns) {
        return type.instantiate(new ValueAccess() {
            @Override
            public @Nullable Object[] getValues() {
                return COLUMNS.stream().map(columns::get).toArray();
            }

            @Override
            public <T> @Nullable T getValue(int index, Class<T> expected) {
                return expected.cast(columns.get(COLUMNS.get(index)));
            }
        });
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> json(Map<String, @Nullable Object> columns) {
        return (Map<String, Object>) Objects.requireNonNull(columns.get("config"));
    }
}
