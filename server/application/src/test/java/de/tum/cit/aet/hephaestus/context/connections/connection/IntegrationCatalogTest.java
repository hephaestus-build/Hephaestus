package de.tum.cit.aet.hephaestus.context.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.TestTool;
import de.tum.cit.aet.hephaestus.context.connections.contract.Connections;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectableTool;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionSettingsType;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class IntegrationCatalogTest extends BaseUnitTest {
    private static IntegrationCatalog catalog(ConnectableTool... tools) {
        return new IntegrationCatalog(
                List.of(tools),
                TestTool.tools().stream()
                        .map(tool -> new ConnectionSettingsType(
                                tool.kind(), tool.kind().name(), TestTool.Settings.class))
                        .toList());
    }

    @Test
    void shouldAllowSeveralConnectionsOnlyOfAToolThatDeclaresThem() {
        var several = new ConnectableTool(IntegrationKind.OUTLINE, true, Set.of(), null, false, true, true);
        var one = new ConnectableTool(IntegrationKind.GITLAB, true, Set.of(), null, false, true, false);
        var catalog = catalog(several, one);

        assertThat(catalog.severalConnections(IntegrationKind.OUTLINE)).isTrue();
        assertThat(catalog.severalConnections(IntegrationKind.GITLAB)).isFalse();
        assertThat(catalog.severalConnections(IntegrationKind.SLACK)).isFalse();
    }

    @Test
    void shouldReportTheStateOfEachDeclaredTool() {
        var catalog = catalog(
                new ConnectableTool(IntegrationKind.GITHUB, true),
                new ConnectableTool(IntegrationKind.GITLAB, false),
                new ConnectableTool(IntegrationKind.OUTLINE, true));

        assertThat(catalog.tools())
                .isEqualTo(Map.of(
                        "github",
                        new Connections.Tool(true, "SCM", "GitHub"),
                        "gitlab",
                        new Connections.Tool(false, "SCM", "GitLab"),
                        "outline",
                        new Connections.Tool(true, "DOCUMENTATION", "Outline")));
    }
}
