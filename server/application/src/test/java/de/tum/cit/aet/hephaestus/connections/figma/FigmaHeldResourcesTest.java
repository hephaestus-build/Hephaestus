package de.tum.cit.aet.hephaestus.connections.figma;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.connections.api.ApiCredentialProvider.BearerToken;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig.FigmaConfig;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import org.junit.jupiter.api.Test;

class FigmaHeldResourcesTest extends BaseUnitTest {
    @Test
    void shouldHoldNothingAtFigma() {
        assertThat(new FigmaHeldResources().of(null, new FigmaConfig(), new BearerToken("figd", null)))
                .isEmpty();
    }
}
