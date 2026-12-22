package de.tum.cit.aet.hephaestus.connections.provider.figma.connection;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.connections.provider.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import org.junit.jupiter.api.Test;

class FigmaHeldResourcesTest extends BaseUnitTest {
    @Test
    void shouldHoldNothingAtFigma() {
        assertThat(new FigmaHeldResources().of(new FigmaConfig(null), new BearerToken("figd", null)))
                .isEmpty();
    }
}
