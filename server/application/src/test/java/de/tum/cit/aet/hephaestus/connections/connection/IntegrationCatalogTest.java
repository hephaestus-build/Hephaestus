package de.tum.cit.aet.hephaestus.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectableTool;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import org.junit.jupiter.api.Test;

class IntegrationCatalogTest extends BaseUnitTest {
    @Test
    void shouldGiveOnlyEnabledToolPathsWhenOneToolIsOff() {
        var catalog = new IntegrationCatalog(
                List.of(
                        new ConnectableTool(IntegrationKind.GITHUB, true),
                        new ConnectableTool(IntegrationKind.GITLAB, false),
                        new ConnectableTool(IntegrationKind.OUTLINE, true)),
                List.of());

        assertThat(catalog.enabledTools()).containsExactlyInAnyOrder("github", "outline");
    }
}
