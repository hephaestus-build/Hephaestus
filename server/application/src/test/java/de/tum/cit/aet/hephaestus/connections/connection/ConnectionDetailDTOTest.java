package de.tum.cit.aet.hephaestus.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.ConnectionProblemAction;
import de.tum.cit.aet.hephaestus.connections.api.ConnectionProblemType;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationState;
import de.tum.cit.aet.hephaestus.connections.outline.OutlineConfig;
import de.tum.cit.aet.hephaestus.connections.scm.gitlab.connect.GitLabConfig;
import java.time.Instant;
import java.time.LocalDate;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.ObjectMapper;

@Tag("unit")
class ConnectionDetailDTOTest {

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void shouldKeepTheStoredConfigurationOutOfTheAnswer() {
        Connection connection = outlineConnection(new OutlineConfig("https://o.test"));

        assertThat(mapper.writeValueAsString(ConnectionDetailDTO.from(connection)))
                .contains("\"kind\":\"OUTLINE\"")
                .doesNotContain("https://o.test");
    }

    @Test
    void shouldExposeGitlabExpiryOnlyThroughTypedSafeFields() {
        LocalDate expiry = LocalDate.of(2026, 12, 5);
        Instant checked = Instant.parse("2026-09-30T03:00:00Z");
        Connection connection = new Connection(
                7L,
                IntegrationKind.GITLAB,
                "group",
                new GitLabConfig("https://gitlab.com", 42L, new ConnectionConfig.TokenMetadata(expiry, checked)));
        ConnectionFixtures.reachState(connection, IntegrationState.ACTIVE);
        ConnectionFixtures.report(connection, ConnectionProblemType.WEBHOOK_CONNECTION_ERROR, checked);
        stampPersistenceFields(connection);
        ConnectionDetailDTO dto = ConnectionDetailDTO.from(connection);
        assertThat(dto.tokenExpiresAt()).isEqualTo(expiry);
        assertThat(dto.tokenExpiryCheckedAt()).isEqualTo(checked);
        assertThat(dto.problem())
                .isEqualTo(new ConnectionProblemDTO(
                        ConnectionProblemType.WEBHOOK_CONNECTION_ERROR, ConnectionProblemAction.ASK_OPERATOR, checked));
        assertThat(mapper.writeValueAsString(dto)).contains("2026-12-05").doesNotContain("tokenMetadata");
    }

    private Connection outlineConnection(ConnectionConfig config) {
        Connection connection = new Connection(7L, IntegrationKind.OUTLINE, "https://o.test", config);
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
