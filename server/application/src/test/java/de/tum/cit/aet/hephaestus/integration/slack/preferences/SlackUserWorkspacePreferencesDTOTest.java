package de.tum.cit.aet.hephaestus.integration.slack.preferences;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import io.swagger.v3.oas.annotations.media.Schema;
import org.junit.jupiter.api.Test;

class SlackUserWorkspacePreferencesDTOTest extends BaseUnitTest {

    @Test
    void shouldMarkThePausedFlagRequiredSoTheGeneratedClientsTypeItAsABoolean() throws NoSuchFieldException {
        Schema schema = SlackUserWorkspacePreferencesDTO.class
                .getDeclaredField("paused")
                .getAnnotation(Schema.class);

        assertThat(schema).isNotNull();
        assertThat(schema.requiredMode()).isEqualTo(Schema.RequiredMode.REQUIRED);
    }
}
