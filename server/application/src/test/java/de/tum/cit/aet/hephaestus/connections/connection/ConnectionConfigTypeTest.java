package de.tum.cit.aet.hephaestus.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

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
            "github_app_id", "gitlab_group_id", "github_installation_id", "server_url", "config", "slack_team_id");

    private final ConnectionConfigType type = new ConnectionConfigType();

    static Stream<ConnectionConfig> configs() {
        return Stream.of(
                new ConnectionConfig.GitHubAppConfig(42L, 7L, "org", "https://github.example.test"),
                new ConnectionConfig.GitHubAppConfig(42L, "org", null),
                new ConnectionConfig.GitHubPatConfig("org", "https://github.example.test"),
                new ConnectionConfig.GitLabConfig(
                                "https://gitlab.example.test/path",
                                4_000_000_000L,
                                new ConnectionConfig.GitLabTokenMetadata(
                                        LocalDate.of(2027, 1, 1), Instant.parse("2026-10-15T10:00:00Z")))
                        .withProjectExclusions(ConnectionConfig.GitLabProjectExclusions.empty()
                                .stop(7001L, UUID.fromString("6f1c2a3b-4d5e-4f60-8a71-92b3c4d5e6f7"))),
                new ConnectionConfig.SlackConfig("T42", "Team", 14),
                new ConnectionConfig.SlackConfig(null, null, null),
                new ConnectionConfig.OutlineConfig("https://outline.example.test"),
                new ConnectionConfig.OutlineConfig(null),
                new ConnectionConfig.FigmaConfig());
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
        var app = store(new ConnectionConfig.GitHubAppConfig(42L, 7L, "org", null));
        assertThat(app)
                .containsEntry("github_installation_id", 42L)
                .containsEntry("github_app_id", 7L)
                .containsEntry("server_url", "https://github.com")
                .containsEntry("gitlab_group_id", null)
                .containsEntry("slack_team_id", null);
        assertThat(store(new ConnectionConfig.GitLabConfig("https://gitlab.example.test", 9L, null)))
                .containsEntry("gitlab_group_id", 9L)
                .containsEntry("server_url", "https://gitlab.example.test")
                .containsEntry("github_installation_id", null);
        assertThat(store(new ConnectionConfig.SlackConfig("T42", null, null)))
                .containsEntry("slack_team_id", "T42")
                .containsEntry("server_url", null);
    }

    @Test
    void shouldRefuseAStoredGitHubConnectionWithoutAServerInsteadOfReadingItAsGitHubCom() {
        var stored = store(new ConnectionConfig.GitHubPatConfig("org", "https://github.example.test"));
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
