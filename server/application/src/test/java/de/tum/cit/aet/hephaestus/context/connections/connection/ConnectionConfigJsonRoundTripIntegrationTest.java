package de.tum.cit.aet.hephaestus.context.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.TestTool;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionConfig;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionSettingsType;
import de.tum.cit.aet.hephaestus.context.connections.integrations.quillroom.QuillroomConnection;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.connection.GitHubPatConfig;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.connection.OutlineConfig;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.SlackConfig;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.type.filter.AssignableTypeFilter;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Persist + flush + clear + re-fetch the {@link ConnectionConfig} of each tool and
 * assert that the typed columns and the JSONB column round-trip identically (subtype, fields, discriminator).
 * Also pins the {@code @PrePersist} kind/config compatibility guard.
 */
@Transactional("fixtureTransactionManager")
class ConnectionConfigJsonRoundTripIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private ConnectionRepository connectionRepository;

    @Autowired
    private WorkspaceRepository workspaceRepository;

    @Autowired
    private EntityManager entityManager;

    @Autowired
    private OwnerScope owners;

    @Autowired
    private List<ConnectionSettingsType> types;

    private final JsonMapper objectMapper = new JsonMapper();

    private Workspace workspace;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        workspace = workspaceRepository.save(WorkspaceTestFixtures.activeWorkspace("conn-roundtrip"));
        owners.ofWorkspaceJob(workspace.getId());
    }

    /** The names are in stored rows, so they never change. */
    @Test
    void shouldRegisterTheSettingsOfEachToolUnderTheirStoredName() {
        var scanner = new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter(new AssignableTypeFilter(ConnectionConfig.class));
        scanner.addExcludeFilter(new AssignableTypeFilter(TestTool.Settings.class));
        scanner.addExcludeFilter(new AssignableTypeFilter(QuillroomConnection.Settings.class));
        scanner.addExcludeFilter((type, types) ->
                type.getClassMetadata().getClassName().startsWith(ConnectionConfigTypeTest.class.getName() + "$"));
        var written = scanner.findCandidateComponents("de.tum.cit.aet.hephaestus").stream()
                .map(BeanDefinition::getBeanClassName)
                .toList();

        var product = types.stream()
                .filter(type -> !type.kind().equals(QuillroomConnection.KIND))
                .toList();
        assertThat(product).extracting(type -> type.settings().getName()).containsExactlyInAnyOrderElementsOf(written);
        assertThat(product)
                .extracting(ConnectionSettingsType::storedName)
                .containsExactlyInAnyOrder("GITHUB_APP", "GITHUB_PAT", "GITLAB", "SLACK", "OUTLINE", "FIGMA");
    }

    @Test
    void gitHubAppConfig_roundTrips() {
        GitHubAppConfig original = new GitHubAppConfig(42L, "https://ghes.example.com");
        Long id = persistAndClear(IntegrationKind.GITHUB, original);

        Connection reloaded = connectionRepository.findById(id).orElseThrow();
        assertThat(reloaded.getConfig()).isInstanceOf(GitHubAppConfig.class);
        GitHubAppConfig cfg = (GitHubAppConfig) reloaded.getConfig();
        assertThat(cfg.installationId()).isEqualTo(42L);
        assertThat(cfg.serverUrl()).isEqualTo("https://ghes.example.com");

        assertDiscriminator(id, "GITHUB_APP");
    }

    @Test
    void gitHubPatConfig_roundTrips() {
        GitHubPatConfig original = new GitHubPatConfig(null, 42L);
        Long id = persistAndClear(IntegrationKind.GITHUB, original);

        Connection reloaded = connectionRepository.findById(id).orElseThrow();
        assertThat(reloaded.getConfig()).isInstanceOf(GitHubPatConfig.class);
        GitHubPatConfig cfg = (GitHubPatConfig) reloaded.getConfig();
        assertThat(cfg.serverUrl()).isEqualTo("https://github.com");
        assertThat(cfg.accountId()).isEqualTo(42L);
        // Two workspaces can read one account with a token, so it is not the account that belongs to one workspace.
        assertThat(reloaded.getProviderAccountId()).isNull();

        assertDiscriminator(id, "GITHUB_PAT");
    }

    @Test
    void gitLabConfig_roundTrips() {
        GitLabConfig original = new GitLabConfig("https://gitlab.example.com", 1234L, null);
        Long id = persistAndClear(IntegrationKind.GITLAB, original);

        Connection reloaded = connectionRepository.findById(id).orElseThrow();
        assertThat(reloaded.getConfig()).isInstanceOf(GitLabConfig.class);
        GitLabConfig cfg = (GitLabConfig) reloaded.getConfig();
        assertThat(cfg.serverUrl()).isEqualTo("https://gitlab.example.com");
        assertThat(cfg.gitlabGroupId()).isEqualTo(1234L);

        assertDiscriminator(id, "GITLAB");
    }

    @Test
    void shouldReadAndUpdateAReleasedGitLabConfigWithAFieldThatNoReleaseMapsNow() {
        Long id = persistAndClear(IntegrationKind.GITLAB, new GitLabConfig("https://gitlab.example.test", 42L, null));
        entityManager
                .createNativeQuery("""
                UPDATE connection SET config = CAST(:config AS jsonb)
                WHERE id = :id AND workspace_id = :workspaceId
                """)
                .setParameter("config", """
                        {"mode":"GITLAB","signingMode":"PLAINTEXT",
                         "enabledStreams":["issues"],"tokenMetadata":null}
                        """)
                .setParameter("id", id)
                .setParameter("workspaceId", workspace.getId())
                .executeUpdate();
        entityManager.clear();

        Connection connection = connectionRepository.findById(id).orElseThrow();
        var config = (GitLabConfig) connection.getConfig();
        assertThat(config.gitlabGroupId()).isEqualTo(42L);
        var metadata = new ConnectionConfig.TokenMetadata(
                LocalDate.of(2027, 1, 1), Instant.parse("2026-10-15T10:00:00Z"), null);
        connection.setConfig(config.withGitlabGroupId(43L).withTokenMetadata(metadata));
        connectionRepository.saveAndFlush(connection);
        entityManager.clear();

        var reloaded =
                (GitLabConfig) connectionRepository.findById(id).orElseThrow().getConfig();
        assertThat(reloaded.gitlabGroupId()).isEqualTo(43L);
        assertThat(reloaded.tokenMetadata()).isEqualTo(metadata);
    }

    @Test
    void slackConfig_roundTrips() {
        SlackConfig original = new SlackConfig("T123", "Acme Slack", /* retentionDays */ null);
        Long id = persistAndClear(IntegrationKind.SLACK, original);

        Connection reloaded = connectionRepository.findById(id).orElseThrow();
        assertThat(reloaded.getConfig()).isInstanceOf(SlackConfig.class);
        SlackConfig cfg = (SlackConfig) reloaded.getConfig();
        assertThat(cfg.teamId()).isEqualTo("T123");
        assertThat(cfg.teamName()).isEqualTo("Acme Slack");

        assertDiscriminator(id, "SLACK");
    }

    /** A stored Slack config may carry {@code notificationChannelId} and {@code teamLabel}, which are unmapped. */
    @Test
    void shouldReadASlackConfigWhenItCarriesUnmappedKeys() {
        Long id = persistAndClear(IntegrationKind.SLACK, new SlackConfig("T456", "Legacy Slack", 14));
        entityManager
                .createNativeQuery("UPDATE connection SET config = config || "
                        + "'{\"notificationChannelId\":\"C123\",\"teamLabel\":\"Platform\"}'::jsonb "
                        + "WHERE id = :id AND workspace_id = :wsId")
                .setParameter("id", id)
                .setParameter("wsId", workspace.getId())
                .executeUpdate();
        entityManager.clear();

        SlackConfig cfg =
                (SlackConfig) connectionRepository.findById(id).orElseThrow().getConfig();
        assertThat(cfg.teamId()).isEqualTo("T456");
        assertThat(cfg.retentionDays()).isEqualTo(14);
    }

    @Test
    void outlineConfig_roundTrips() {
        OutlineConfig original = new OutlineConfig("https://outline.example.com", "team-1");
        Long id = persistAndClear(IntegrationKind.OUTLINE, original);

        Connection reloaded = connectionRepository.findById(id).orElseThrow();
        assertThat(reloaded.getConfig()).isInstanceOf(OutlineConfig.class);
        OutlineConfig cfg = (OutlineConfig) reloaded.getConfig();
        assertThat(cfg.serverUrl()).isEqualTo("https://outline.example.com");
        assertThat(cfg.teamId()).isEqualTo("team-1");

        assertDiscriminator(id, "OUTLINE");
    }

    @Test
    void prePersist_rejectsKindConfigMismatch() {
        GitHubAppConfig wrong = new GitHubAppConfig(1L, null);
        Connection bad = new Connection(workspace.getId(), IntegrationKind.GITLAB, wrong);
        // Spring wraps the @PrePersist IllegalStateException in InvalidDataAccessApiUsageException.
        assertThatThrownBy(() -> {
                    connectionRepository.save(bad);
                    entityManager.flush();
                })
                .hasRootCauseInstanceOf(IllegalStateException.class)
                .hasMessageContaining("GITLAB")
                .hasMessageContaining("GitHubAppConfig");
    }

    @Test
    void version_incrementsOnUpdate() {
        Connection conn = new Connection(workspace.getId(), IntegrationKind.GITHUB, new GitHubPatConfig(null));
        Connection saved = connectionRepository.save(conn);
        entityManager.flush();
        Long v0 = saved.getVersion();

        saved.setDisplayName("changed");
        connectionRepository.save(saved);
        entityManager.flush();
        assertThat(saved.getVersion()).isGreaterThan(v0);
    }

    static Stream<Arguments> configsWithTheirAccount() {
        return Stream.of(
                Arguments.of(IntegrationKind.GITHUB, new GitHubAppConfig(9_123L, null), "9123"),
                Arguments.of(IntegrationKind.GITHUB, new GitHubPatConfig(null), null),
                Arguments.of(IntegrationKind.GITLAB, new GitLabConfig("https://gitlab.com", 42L, null), "42"),
                Arguments.of(IntegrationKind.SLACK, new SlackConfig("T9", null, null), "T9"),
                Arguments.of(
                        IntegrationKind.OUTLINE, new OutlineConfig("https://outline.example.com", "team-9"), "team-9"));
    }

    /** A query reads the account from the columns, and the entity reads it from its settings. */
    @ParameterizedTest
    @MethodSource("configsWithTheirAccount")
    void shouldNameTheSameAccountInAQueryAndOnTheEntity(
            IntegrationKind kind, ConnectionConfig config, @Nullable String account) {
        Long id = persistAndClear(kind, config);

        assertThat(entityManager
                        .createQuery(
                                "SELECT c.providerAccountId FROM Connection c WHERE c.id = :id"
                                        + " AND c.workspaceId = :workspaceId",
                                String.class)
                        .setParameter("id", id)
                        .setParameter("workspaceId", workspace.getId())
                        .getResultList())
                .containsExactly(account);
        assertThat(connectionRepository.findById(id).orElseThrow().getProviderAccountId())
                .isEqualTo(account);
        if (account != null)
            assertThat(connectionRepository.findByProviderAccount(workspace.getId(), kind, account))
                    .map(Connection::getId)
                    .contains(id);
    }

    private Long persistAndClear(IntegrationKind kind, ConnectionConfig config) {
        Connection conn = new Connection(workspace.getId(), kind, config);
        Connection saved = connectionRepository.save(conn);
        entityManager.flush();
        entityManager.clear();
        return saved.getId();
    }

    private void assertDiscriminator(Long id, String expectedType) {
        assertThat(storedConfig(id).path("mode").asString(null)).isEqualTo(expectedType);
    }

    private JsonNode storedConfig(Long id) {
        // workspace_id predicate satisfies the tenancy statement inspector on the
        // workspace-scoped `connection` table.
        return objectMapper.readTree((String) entityManager
                .createNativeQuery("SELECT config::text FROM connection WHERE id = :id AND workspace_id = :wsId")
                .setParameter("id", id)
                .setParameter("wsId", workspace.getId())
                .getSingleResult());
    }
}
