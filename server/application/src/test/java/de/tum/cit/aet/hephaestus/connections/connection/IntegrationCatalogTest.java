package de.tum.cit.aet.hephaestus.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.TestTool;
import de.tum.cit.aet.hephaestus.connections.contract.Connections;
import de.tum.cit.aet.hephaestus.connections.integrations.ConnectableTool;
import de.tum.cit.aet.hephaestus.connections.integrations.ConnectionSettingsType;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import java.util.Map;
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

    /** One Slack workspace for each workspace is a decision about the product, not a missing part. */
    @Test
    void shouldLetAWorkspaceHaveSeveralConnectionsOfOutlineAndOfSourceControlButOneOfSlack() {
        var catalog = catalog(
                new ConnectableTool(IntegrationKind.GITLAB, true),
                new ConnectableTool(IntegrationKind.OUTLINE, true),
                new ConnectableTool(IntegrationKind.SLACK, true));

        assertThat(catalog.connectableKinds().stream().filter(catalog::severalConnections))
                .containsExactlyInAnyOrder(IntegrationKind.GITLAB, IntegrationKind.OUTLINE);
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
