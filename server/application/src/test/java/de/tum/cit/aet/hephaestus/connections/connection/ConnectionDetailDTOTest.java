package de.tum.cit.aet.hephaestus.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationState;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Set;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.ObjectMapper;

@Tag("unit")
class ConnectionDetailDTOTest {

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void shouldKeepTheStoredConfigurationOutOfTheAnswer() {
        Connection connection = outlineConnection(
                new ConnectionConfig.OutlineConfig("https://o.test", "sub-1", "key/route", Set.of("documents")));

        assertThat(mapper.writeValueAsString(ConnectionDetailDTO.from(connection)))
                .contains("\"kind\":\"OUTLINE\"")
                .doesNotContain("https://o.test", "sub-1", "key/route", "documents");
    }

    @Test
    void shouldExposeGitlabExpiryOnlyThroughTypedSafeFields() {
        Workspace workspace = new Workspace();
        workspace.setId(7L);
        LocalDate expiry = LocalDate.of(2026, 12, 5);
        Instant checked = Instant.parse("2026-09-30T03:00:00Z");
        Connection connection = new Connection(
                workspace,
                IntegrationKind.GITLAB,
                "group",
                new ConnectionConfig.GitLabConfig(
                                "https://gitlab.com",
                                42L,
                                null,
                                Set.of(),
                                new ConnectionConfig.GitLabTokenMetadata(expiry, checked))
                        .withGitlabWebhookId(99L)
                        .withWebhookFailure(ConnectionConfig.WebhookFailure.CONNECTION_ERROR));
        stampPersistenceFields(connection);
        ConnectionDetailDTO dto = ConnectionDetailDTO.from(connection);
        assertThat(dto.tokenExpiresAt()).isEqualTo(expiry);
        assertThat(dto.tokenExpiryCheckedAt()).isEqualTo(checked);
        assertThat(dto.webhookFailure()).isEqualTo(ConnectionConfig.WebhookFailure.CONNECTION_ERROR);
        assertThat(mapper.writeValueAsString(dto)).contains("2026-12-05").doesNotContain("tokenMetadata");
    }

    private Connection outlineConnection(ConnectionConfig config) {
        Workspace workspace = new Workspace();
        workspace.setId(7L);
        Connection connection = new Connection(workspace, IntegrationKind.OUTLINE, "https://o.test", config);
        ConnectionFixtures.reachState(connection, IntegrationState.ACTIVE);
        stampPersistenceFields(connection);
        return connection;
    }

    /** id/createdAt/updatedAt normally come from JPA; the DTO would NPE on null Instants. */
    private static void stampPersistenceFields(Connection c) {
        ReflectionTestUtils.setField(c, "id", 1L);
        ReflectionTestUtils.setField(c, "createdAt", Instant.parse("2026-01-01T00:00:00Z"));
        ReflectionTestUtils.setField(c, "updatedAt", Instant.parse("2026-01-02T00:00:00Z"));
    }
}
