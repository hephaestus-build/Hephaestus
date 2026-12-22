package de.tum.cit.aet.hephaestus.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.outline.OutlineConfig;
import de.tum.cit.aet.hephaestus.connections.scm.github.connect.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.connections.scm.github.connect.GitHubPatConfig;
import de.tum.cit.aet.hephaestus.connections.scm.gitlab.connect.GitLabConfig;
import de.tum.cit.aet.hephaestus.connections.scm.gitlab.connect.GitLabProjectExclusions;
import de.tum.cit.aet.hephaestus.connections.slack.connect.SlackConfig;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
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
@Transactional
class ConnectionConfigJsonRoundTripIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private ConnectionRepository connectionRepository;

    @Autowired
    private WorkspaceRepository workspaceRepository;

    @Autowired
    private EntityManager entityManager;

    @Autowired
    private List<ConnectionSettingsType> types;

    private final JsonMapper objectMapper = new JsonMapper();

    private Workspace workspace;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        workspace = workspaceRepository.save(WorkspaceTestFixtures.activeWorkspace("conn-roundtrip"));
    }

    /** The names are in stored rows, so they never change. */
    @Test
    void shouldRegisterTheSettingsOfEachToolUnderTheirStoredName() {
        var scanner = new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter(new AssignableTypeFilter(ConnectionConfig.class));
        var written = scanner.findCandidateComponents("de.tum.cit.aet.hephaestus").stream()
                .map(BeanDefinition::getBeanClassName)
                .toList();

        assertThat(types).extracting(type -> type.settings().getName()).containsExactlyInAnyOrderElementsOf(written);
        assertThat(types)
                .extracting(ConnectionSettingsType::storedName)
                .containsExactlyInAnyOrder("GITHUB_APP", "GITHUB_PAT", "GITLAB", "SLACK", "OUTLINE", "FIGMA");
    }

    @Test
    void gitHubAppConfig_roundTrips() {
        GitHubAppConfig original = new GitHubAppConfig(42L, "acme-org", "https://ghes.example.com");
        Long id = persistAndClear(IntegrationKind.GITHUB, "installation-42", original);

        Connection reloaded = connectionRepository.findById(id).orElseThrow();
        assertThat(reloaded.getConfig()).isInstanceOf(GitHubAppConfig.class);
        GitHubAppConfig cfg = (GitHubAppConfig) reloaded.getConfig();
        assertThat(cfg.installationId()).isEqualTo(42L);
        assertThat(cfg.orgLogin()).isEqualTo("acme-org");
        assertThat(cfg.serverUrl()).isEqualTo("https://ghes.example.com");

        assertDiscriminator(id, "GITHUB_APP");
    }

    @Test
    void gitHubPatConfig_roundTrips() {
        GitHubPatConfig original = new GitHubPatConfig("acme-org", null);
        Long id = persistAndClear(IntegrationKind.GITHUB, "pat", original);

        Connection reloaded = connectionRepository.findById(id).orElseThrow();
        assertThat(reloaded.getConfig()).isInstanceOf(GitHubPatConfig.class);
        GitHubPatConfig cfg = (GitHubPatConfig) reloaded.getConfig();
        assertThat(cfg.orgLogin()).isEqualTo("acme-org");
        assertThat(cfg.serverUrl()).isEqualTo("https://github.com");

        assertDiscriminator(id, "GITHUB_PAT");
    }

    @Test
    void gitLabConfig_roundTrips() {
        GitLabConfig original = new GitLabConfig("https://gitlab.example.com", 1234L, null);
        Long id = persistAndClear(IntegrationKind.GITLAB, "https://gitlab.example.com", original);

        Connection reloaded = connectionRepository.findById(id).orElseThrow();
        assertThat(reloaded.getConfig()).isInstanceOf(GitLabConfig.class);
        GitLabConfig cfg = (GitLabConfig) reloaded.getConfig();
        assertThat(cfg.serverUrl()).isEqualTo("https://gitlab.example.com");
        assertThat(cfg.gitlabGroupId()).isEqualTo(1234L);

        assertDiscriminator(id, "GITLAB");
    }

    @Test
    void shouldKeepReleasedGitLabProjectExclusionsThroughReadAndConfigUpdates() {
        Long id = persistAndClear(
                IntegrationKind.GITLAB,
                "https://gitlab.example.test",
                new GitLabConfig("https://gitlab.example.test", 42L, null));
        entityManager
                .createNativeQuery("""
                UPDATE connection SET config = CAST(:config AS jsonb)
                WHERE id = :id AND workspace_id = :workspaceId
                """)
                .setParameter("config", """
                        {"mode":"GITLAB","signingMode":"PLAINTEXT",
                         "enabledStreams":["issues"],"tokenMetadata":null,
                         "projectExclusions":{"nativeIds":[7001,7002]}}
                        """)
                .setParameter("id", id)
                .setParameter("workspaceId", workspace.getId())
                .executeUpdate();
        entityManager.clear();

        Connection connection = connectionRepository.findById(id).orElseThrow();
        var config = (GitLabConfig) connection.getConfig();
        var expected = new GitLabProjectExclusions(Set.of(7001L, 7002L), Map.of());
        assertThat(config.projectExclusions()).isEqualTo(expected);
        var metadata =
                new ConnectionConfig.TokenMetadata(LocalDate.of(2027, 1, 1), Instant.parse("2026-10-15T10:00:00Z"));
        connection.setConfig(config.withGitlabGroupId(43L).withTokenMetadata(metadata));
        connectionRepository.saveAndFlush(connection);
        entityManager.clear();

        var reloaded =
                (GitLabConfig) connectionRepository.findById(id).orElseThrow().getConfig();
        assertThat(reloaded.projectExclusions()).isEqualTo(expected);
        assertThat(reloaded.gitlabGroupId()).isEqualTo(43L);
        assertThat(reloaded.tokenMetadata()).isEqualTo(metadata);
        Object stored = entityManager
                .createNativeQuery("""
                SELECT (config -> 'projectExclusions') @> CAST(:expected AS jsonb)
                       AND CAST(:expected AS jsonb) @> (config -> 'projectExclusions')
                FROM connection WHERE id = :id AND workspace_id = :workspaceId
                """)
                .setParameter("expected", "{\"nativeIds\":[7001,7002],\"stopReceipts\":{}}")
                .setParameter("id", id)
                .setParameter("workspaceId", workspace.getId())
                .getSingleResult();
        assertThat(stored).isEqualTo(true);
    }

    @Test
    void shouldKeepGitLabStopReceiptsThroughReadAndConfigUpdates() {
        UUID receipt = UUID.fromString("6f1c2a3b-4d5e-4f60-8a71-92b3c4d5e6f7");
        var exclusions = GitLabProjectExclusions.empty().stop(7001L, receipt);
        Long id = persistAndClear(
                IntegrationKind.GITLAB,
                "https://gitlab.example.test",
                new GitLabConfig("https://gitlab.example.test", 42L, null).withProjectExclusions(exclusions));

        Connection connection = connectionRepository.findById(id).orElseThrow();
        var config = (GitLabConfig) connection.getConfig();
        assertThat(config.projectExclusions()).isEqualTo(exclusions);
        assertThat(config.projectExclusions().stopReceipt(7001L)).contains(receipt);
        connection.setConfig(config.withGitlabGroupId(43L));
        connectionRepository.saveAndFlush(connection);
        entityManager.clear();

        var reloaded =
                (GitLabConfig) connectionRepository.findById(id).orElseThrow().getConfig();
        assertThat(reloaded.projectExclusions()).isEqualTo(exclusions);
    }

    @Test
    void slackConfig_roundTrips() {
        SlackConfig original = new SlackConfig("T123", "Acme Slack", /* retentionDays */ null);
        Long id = persistAndClear(IntegrationKind.SLACK, "T123", original);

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
        Long id = persistAndClear(IntegrationKind.SLACK, "T456", new SlackConfig("T456", "Legacy Slack", 14));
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
        OutlineConfig original = new OutlineConfig("https://outline.example.com");
        Long id = persistAndClear(IntegrationKind.OUTLINE, "https://outline.example.com", original);

        Connection reloaded = connectionRepository.findById(id).orElseThrow();
        assertThat(reloaded.getConfig()).isInstanceOf(OutlineConfig.class);
        OutlineConfig cfg = (OutlineConfig) reloaded.getConfig();
        assertThat(cfg.serverUrl()).isEqualTo("https://outline.example.com");

        assertDiscriminator(id, "OUTLINE");
    }

    @Test
    void prePersist_rejectsKindConfigMismatch() {
        GitHubAppConfig wrong = new GitHubAppConfig(1L, "acme", null);
        Connection bad = new Connection(workspace.getId(), IntegrationKind.GITLAB, "instance-x", wrong);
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
        Connection conn =
                new Connection(workspace.getId(), IntegrationKind.GITHUB, "v-test", new GitHubPatConfig("acme", null));
        Connection saved = connectionRepository.save(conn);
        entityManager.flush();
        Long v0 = saved.getVersion();

        saved.setDisplayName("changed");
        connectionRepository.save(saved);
        entityManager.flush();
        assertThat(saved.getVersion()).isGreaterThan(v0);
    }

    private Long persistAndClear(IntegrationKind kind, String instanceKey, ConnectionConfig config) {
        Connection conn = new Connection(workspace.getId(), kind, instanceKey, config);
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
