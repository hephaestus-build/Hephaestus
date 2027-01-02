package de.tum.cit.aet.hephaestus.context.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.Connection.ReportedProblem;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository.SummaryRow;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionConfig;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.connection.OutlineConfig;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

@Tag("unit")
class ConnectionDetailDTOTest {

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void shouldKeepTheStoredConfigurationOutOfTheAnswer() {
        assertThat(mapper.writeValueAsString(
                        detail(IntegrationKind.OUTLINE, new OutlineConfig("https://o.test", null), Map.of())))
                .contains("\"kind\":\"OUTLINE\"")
                .doesNotContain("https://o.test");
    }

    @Test
    void shouldExposeGitlabExpiryOnlyThroughTypedSafeFields() {
        LocalDate expiry = LocalDate.of(2026, 12, 5);
        Instant checked = Instant.parse("2026-09-30T03:00:00Z");
        ConnectionDetailDTO dto = detail(
                IntegrationKind.GITLAB,
                new GitLabConfig("https://gitlab.com", 42L, new ConnectionConfig.TokenMetadata(expiry, checked, null)),
                Map.of(
                        ConnectionProblemType.WEBHOOK_CONNECTION_ERROR,
                        new ReportedProblem(checked, 1, Set.of(), true)));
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

    private static ConnectionDetailDTO detail(
            IntegrationKind kind, ConnectionConfig config, Map<ConnectionProblemType, ReportedProblem> reported) {
        var row = new SummaryRow(
                1L,
                kind,
                ConnectionState.ACTIVE,
                null,
                Instant.parse("2026-01-01T00:00:00Z"),
                Instant.parse("2026-01-02T00:00:00Z"),
                config,
                true,
                null,
                reported,
                null,
                1L,
                null,
                null,
                null);
        return ConnectionDetailDTO.from(
                row,
                IntegrationNextAction.SYNC,
                null,
                true,
                ConnectionProblemDTO.from(kind, row.problem(), List.of(), false),
                null,
                "\"1\"",
                null,
                null,
                null);
    }
}
