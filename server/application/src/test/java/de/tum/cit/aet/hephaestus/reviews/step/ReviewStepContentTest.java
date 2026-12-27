package de.tum.cit.aet.hephaestus.reviews.step;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;

class ReviewStepContentTest extends BaseUnitTest {
    private static final JsonMapper JSON = new JsonMapper();

    @ParameterizedTest
    @ValueSource(
            strings = {
                "\"a\\u0000b\"",
                "[{\"a\":\"\\ud800\"}]",
                "{\"a\\u0000\":1}",
                "{\"\\udc00\":1}",
                "{\"a\":[1e999]}"
            })
    void shouldRefuseWhatTheDatabaseCannotStore(String value) {
        assertThat(ReviewStepContent.isStorable(JSON.readTree(value))).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"null", "\"\"", "{\"a\":[1,2.5,true,null,\"\\ud83d\\ude00\"]}"})
    void shouldTakeEveryOtherValue(String value) {
        assertThat(ReviewStepContent.isStorable(JSON.readTree(value))).isTrue();
    }

    @Test
    void shouldKeepAnErrorShortOnOneLineAndWithoutACredential() {
        String key = "ghp_" + "a1B2".repeat(9);

        assertThat(ReviewStepContent.error("The call\n with " + key + " failed\0"))
                .startsWith("The call with ")
                .doesNotContain(key, "\n", "\0");
        assertThat(ReviewStepContent.error("x".repeat(2000))).hasSize(500);
        assertThat(ReviewStepContent.error("half \ud800")).isEqualTo("half \ufffd");
        assertThat(ReviewStepContent.error(" ")).isNull();
        assertThat(ReviewStepContent.error(null)).isNull();
    }
}
