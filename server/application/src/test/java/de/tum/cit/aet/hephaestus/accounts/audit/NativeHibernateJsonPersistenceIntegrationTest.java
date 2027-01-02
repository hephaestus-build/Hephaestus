package de.tum.cit.aet.hephaestus.accounts.audit;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.signin.audit.StoredAuthEvent;
import de.tum.cit.aet.hephaestus.context.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.context.connections.connection.audit.ConnectionAudit;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionConfig;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.connection.GitHubPatConfig;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.learning.practice.GroupDefinition;
import de.tum.cit.aet.hephaestus.learning.practice.PracticeGroup;
import de.tum.cit.aet.hephaestus.platform.audit.auth.AuthEvent;
import de.tum.cit.aet.hephaestus.platform.audit.auth.AuthEventData;
import de.tum.cit.aet.hephaestus.platform.audit.spi.ConfigAuditAction;
import de.tum.cit.aet.hephaestus.platform.audit.spi.ConfigAuditActor;
import de.tum.cit.aet.hephaestus.platform.audit.spi.ConfigAuditActorKind;
import de.tum.cit.aet.hephaestus.platform.audit.spi.ConfigAuditEntityType;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

@Transactional("fixtureTransactionManager")
class NativeHibernateJsonPersistenceIntegrationTest extends BaseIntegrationTest {
    private static final String TEXT = " { \"hash\" : \"sha256:abc\", \"text\" : \"雪\\\\path\" } \n";

    @PersistenceContext
    private @Nullable EntityManager entityManager;

    @Autowired
    private JsonMapper mapper;

    @Test
    void shouldPreserveAllFourTextFieldsAfterFlushClearAndReload() {
        var currentEntityManager = Objects.requireNonNull(entityManager);
        var now = Instant.parse("2026-10-01T12:00:00Z");
        var workspace = WorkspaceTestFixtures.activeWorkspace("native-json-text");
        currentEntityManager.persist(workspace);
        var connection = new Connection(workspace.getId(), IntegrationKind.GITHUB, new GitHubPatConfig(null));
        currentEntityManager.persist(connection);
        var auth = StoredAuthEvent.create(
                new AuthEventData(
                        AuthEvent.EventType.LOGIN,
                        AuthEvent.Result.SUCCESS,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        TEXT,
                        null),
                995501L,
                now,
                null,
                null);
        currentEntityManager.persist(auth);
        var config = ConfigAuditEvent.create(
                now,
                null,
                new ConfigAuditActor(ConfigAuditActorKind.SYSTEM, null, null, null, null),
                ConfigAuditEntityType.CATALOG_PRACTICE,
                "text-fixture",
                ConfigAuditAction.UPDATED,
                List.of("hash"),
                TEXT,
                "null");
        currentEntityManager.persist(config);
        var audit = new ConnectionAudit(
                connection.getWorkspaceId(),
                connection.getId(),
                "SUSPEND",
                null,
                null,
                "SYSTEM",
                null,
                null,
                "Connection paused. 雪\\path");
        currentEntityManager.persist(audit);
        currentEntityManager.flush();
        var configId = config.getId();
        var auditId = Objects.requireNonNull(audit.getId());
        currentEntityManager.clear();
        assertThat(Objects.requireNonNull(
                                currentEntityManager.find(StoredAuthEvent.class, new AuthEvent.Id(995501L, now)))
                        .getDetails())
                .isEqualTo(TEXT);
        var loadedConfig = Objects.requireNonNull(currentEntityManager.find(ConfigAuditEvent.class, configId));
        assertThat(loadedConfig.getOldValue()).isEqualTo(TEXT);
        assertThat(loadedConfig.getNewValue()).isEqualTo("null");
        assertThat(Objects.requireNonNull(currentEntityManager.find(ConnectionAudit.class, auditId))
                        .getDetail())
                .isEqualTo("Connection paused. 雪\\path");
    }

    @Test
    void shouldPersistTypedJsonbWithDeclaredTypes() {
        var currentEntityManager = Objects.requireNonNull(entityManager);
        var workspace = WorkspaceTestFixtures.activeWorkspace("native-json-typed");
        currentEntityManager.persist(workspace);
        var metadata = new ConnectionConfig.TokenMetadata(
                LocalDate.of(2027, 1, 1), Instant.parse("2026-10-01T12:00:00Z"), null);
        var config = new GitLabConfig("https://typed.example", 42L, metadata);
        var connection = new Connection(workspace.getId(), IntegrationKind.GITLAB, config);

        currentEntityManager.persist(connection);
        var definition = new GroupDefinition("Typed fixture", "Criteria.", null, null);
        var group = new PracticeGroup();
        group.setWorkspaceId(workspace.getId());
        group.setSlug("native-json-typed");
        group.setName(definition.name());
        group.setCatalogSlug("native-json-typed");
        group.setCatalogBase(definition);
        currentEntityManager.persist(group);
        currentEntityManager.flush();
        var connectionId = connection.getId();
        var groupId = group.getId();
        currentEntityManager.clear();
        assertThat(Objects.requireNonNull(currentEntityManager.find(Connection.class, connectionId))
                        .getConfig())
                .isEqualTo(config);
        assertThat(Objects.requireNonNull(currentEntityManager.find(PracticeGroup.class, groupId))
                        .getCatalogBase())
                .isEqualTo(definition);
        String stored = (String) currentEntityManager
                .createNativeQuery("SELECT config::text FROM connection WHERE id=:id AND workspace_id=:workspace")
                .setParameter("id", connectionId)
                .setParameter("workspace", workspace.getId())
                .getSingleResult();
        var tree = mapper.readTree(stored);
        assertThat(tree.path("mode").asString()).isEqualTo("GITLAB");
        assertThat(tree.path("tokenMetadata").path("checkedAt").asString()).isEqualTo("2026-10-01T12:00:00Z");
        assertThat(tree.path("tokenMetadata").path("expiresAt").asString()).isEqualTo("2027-01-01");
        assertThat(currentEntityManager
                        .createNativeQuery(
                                "SELECT pg_typeof(config)::text FROM connection WHERE id=:id AND workspace_id=:workspace")
                        .setParameter("id", connectionId)
                        .setParameter("workspace", workspace.getId())
                        .getSingleResult())
                .isEqualTo("jsonb");
    }
}
