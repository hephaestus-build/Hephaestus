package de.tum.cit.aet.hephaestus.context.integrations.slack.access.preferences;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import io.swagger.v3.oas.annotations.media.Schema;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class WorkspaceSlackPreferencesDTOTest extends BaseUnitTest {

    @ParameterizedTest
    @ValueSource(strings = "slackAccountConnected")
    void shouldMarkTheFlagRequiredSoTheGeneratedClientsTypeItAsABoolean(String flag) throws NoSuchFieldException {
        Schema schema =
                WorkspaceSlackPreferencesDTO.class.getDeclaredField(flag).getAnnotation(Schema.class);

        assertThat(schema).isNotNull();
        assertThat(schema.requiredMode()).isEqualTo(Schema.RequiredMode.REQUIRED);
    }
}
