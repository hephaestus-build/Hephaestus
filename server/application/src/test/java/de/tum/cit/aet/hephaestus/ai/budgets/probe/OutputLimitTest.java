package de.tum.cit.aet.hephaestus.ai.budgets.probe;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

class OutputLimitTest extends BaseUnitTest {
    private static final ObjectMapper MAPPER = new ObjectMapper();

    @ParameterizedTest
    @ValueSource(strings = {"max_tokens", "max_completion_tokens"})
    void shouldClampAFieldToTheLimitWhenTheRequestAsksForMore(String field) {
        ObjectNode request = object("{\"" + field + "\":16384}");

        assertThat(OutputLimit.clamp(request, 4096)).isEqualTo(4096);

        assertThat(request.toString()).isEqualTo("{\"" + field + "\":4096}");
    }

    @Test
    void shouldClampAnIntegerTooLargeForALongToTheLimit() {
        ObjectNode request = object("{\"max_tokens\":100000000000000000000}");

        assertThat(OutputLimit.clamp(request, 4096)).isEqualTo(4096);
        assertThat(request.path("max_tokens").asLong()).isEqualTo(4096);
    }

    @Test
    void shouldKeepALimitBelowTheModelsLimit() {
        ObjectNode request = object("{\"max_tokens\":100}");

        assertThat(OutputLimit.clamp(request, 4096)).isEqualTo(100);

        assertThat(request.toString()).isEqualTo("{\"max_tokens\":100}");
    }

    @Test
    void shouldKeepAndClampMaxCompletionTokensWhenTheCallerSentIt() {
        ObjectNode request = object("{\"max_completion_tokens\":9000}");

        OutputLimit.clamp(request, 4096);

        assertThat(request.toString())
                .as("no second field is written beside the caller's")
                .isEqualTo("{\"max_completion_tokens\":4096}");
    }

    @Test
    void shouldBoundTheLargestFieldWhenAChatCompletionsRequestNamesBoth() {
        ObjectNode request = object("{\"max_tokens\":300,\"max_completion_tokens\":9000}");

        assertThat(OutputLimit.clamp(request, 4096)).isEqualTo(4096);
        assertThat(request.path("max_tokens").asLong()).isEqualTo(300);
        assertThat(request.path("max_completion_tokens").asLong()).isEqualTo(4096);
    }

    @Test
    void shouldWriteTheLimitInMaxTokensWhenTheRequestNamesNone() {
        ObjectNode request = object("{\"messages\":[]}");

        assertThat(OutputLimit.clamp(request, 4096)).isEqualTo(4096);

        assertThat(request.path("max_tokens").asLong()).isEqualTo(4096);
        assertThat(request.properties()).hasSize(2);
    }

    @Test
    void shouldWriteMaxTokensWhenTheRequestNamesOnlyAForeignField() {
        ObjectNode request = object("{\"max_output_tokens\":10}");

        assertThat(OutputLimit.clamp(request, 4096)).isEqualTo(4096);

        assertThat(request.path("max_tokens").asLong()).isEqualTo(4096);
        assertThat(request.path("max_output_tokens").asLong())
                .as("a foreign field is left as it is")
                .isEqualTo(10);
    }

    @Test
    void shouldWriteMaxTokensWhenTheRequestNamesOnlyAGenerationConfigLimit() {
        ObjectNode request = object("{\"generationConfig\":{\"maxOutputTokens\":10}}");

        assertThat(OutputLimit.clamp(request, 4096)).isEqualTo(4096);
        assertThat(request.path("max_tokens").asLong()).isEqualTo(4096);
    }

    @Test
    void shouldTreatANullFieldAsAbsent() {
        ObjectNode request = object("{\"max_tokens\":null}");

        assertThat(OutputLimit.clamp(request, 4096)).isEqualTo(4096);
        assertThat(request.path("max_tokens").asLong()).isEqualTo(4096);

        ObjectNode both = object("{\"max_tokens\":null,\"max_completion_tokens\":200}");
        assertThat(OutputLimit.clamp(both, 4096)).isEqualTo(200);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "{\"max_tokens\":0}",
                "{\"max_completion_tokens\":-1}",
                "{\"max_tokens\":12.5}",
                "{\"max_tokens\":\"100\"}",
                "{\"max_tokens\":-100000000000000000000}"
            })
    void shouldRefuseAFieldThatIsNotAPositiveWholeNumber(String request) {
        assertThatThrownBy(() -> OutputLimit.clamp(object(request), 4096L)).isInstanceOf(OutputLimit.Refused.class);
    }

    @Test
    void shouldIgnoreAForeignFieldThatIsNotAPositiveWholeNumber() {
        assertThat(OutputLimit.clamp(object("{\"max_output_tokens\":-1}"), 4096L))
                .isEqualTo(4096);
    }

    private static ObjectNode object(String body) {
        return (ObjectNode) MAPPER.readTree(body);
    }
}
