package de.tum.cit.aet.hephaestus.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.integrations.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.integrations.gitlab.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.connections.integrations.outline.connection.OutlineConfig;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.ObjectMapper;

@Tag("unit")
class ConnectionDetailDTOTest {

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void shouldKeepTheStoredConfigurationOutOfTheAnswer() {
        Connection connection = outlineConnection(new OutlineConfig("https://o.test", null));

        assertThat(mapper.writeValueAsString(ConnectionDetailDTO.from(
                        connection,
                        false,
                        ConnectionProblemDTO.from(connection.getKind(), connection.problem(), List.of(), false))))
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
                new GitLabConfig("https://gitlab.com", 42L, new ConnectionConfig.TokenMetadata(expiry, checked, null)));
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        ConnectionFixtures.report(connection, ConnectionProblemType.WEBHOOK_CONNECTION_ERROR, checked);
        stampPersistenceFields(connection);
        ConnectionDetailDTO dto = ConnectionDetailDTO.from(
                connection,
                false,
                ConnectionProblemDTO.from(connection.getKind(), connection.problem(), List.of(), false));
        assertThat(dto.tokenExpiresAt()).isEqualTo(expiry);
        assertThat(dto.tokenExpiryCheckedAt()).isEqualTo(checked);
        assertThat(dto.problem())
                .isEqualTo(new ConnectionProblemDTO(
                        ConnectionProblemType.WEBHOOK_CONNECTION_ERROR,
                        ConnectionProblemAction.ASK_OPERATOR,
                        "Ask the operator of your Hephaestus instance to fix it.",
                        checked,
                        null));
        assertThat(mapper.writeValueAsString(dto)).contains("2026-12-05").doesNotContain("tokenMetadata");
    }

    private Connection outlineConnection(ConnectionConfig config) {
        Connection connection = new Connection(7L, IntegrationKind.OUTLINE, config);
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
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
