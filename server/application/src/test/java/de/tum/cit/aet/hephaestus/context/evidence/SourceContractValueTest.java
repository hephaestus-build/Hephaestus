package de.tum.cit.aet.hephaestus.context.evidence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import de.tum.cit.aet.hephaestus.context.entities.items.SourceKind;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

@Tag("unit")
class SourceContractValueTest {

    private final JsonMapper objectMapper = JsonMapper.builder().build();

    @Test
    void shouldSerializeSourceIdentifiersAsStrings() throws Exception {
        SourceKind kind = new SourceKind("scm.pull-request.diff");

        String json = objectMapper.writeValueAsString(kind);

        assertThat(json).isEqualTo("\"scm.pull-request.diff\"");
        assertThat(objectMapper.readValue(json, SourceKind.class)).isEqualTo(kind);
    }

    @Test
    void shouldRejectInvalidIdentifiersAndVersions() {
        assertThatIllegalArgumentException().isThrownBy(() -> new SourceKind("SCM_DIFF"));
        assertThatIllegalArgumentException().isThrownBy(() -> new SourceContractVersion("1"));
    }
}
