package de.tum.cit.aet.hephaestus.reviews.step;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class ReviewStepContentTest extends BaseUnitTest {
    @Test
    void shouldMaskKeysInFieldNamesAndEveryTextValue() {
        var json = new JsonMapper();
        String key = "ghp_" + "aZ12".repeat(9);
        var original = json.createObjectNode().put("label", key);
        original.putArray("refused")
                .addObject()
                .put("reason", key)
                .putObject("answer")
                .put(key, "Use " + key);
        var masked = ReviewStepContent.masked(original);
        assertThat(json.writeValueAsString(masked)).doesNotContain(key);
        assertThat(masked.path("label").asString()).isNotBlank();
        assertThat(masked.path("refused").path(0).path("answer").size()).isEqualTo(1);
    }
}
