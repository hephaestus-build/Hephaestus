package de.tum.cit.aet.hephaestus.mentor.review.board;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** The schema and the reply check accept the same fields and citation limits. */
@Tag("unit")
class BoardSealToolSchemaTest {
    private static final String UUID_PATTERN = "^" + BoardFeedbackReply.UUID_TEXT.pattern() + "$";

    @Test
    void shouldRequireOnlyTheBodyAndCitations() {
        var schema = new ObjectMapper().readTree(BoardFeedbackHandler.TOOL_PARAMETERS);
        assertThat(BoardFeedbackReply.FIELDS).containsExactlyInAnyOrder("body", "citations");
        assertThat(schema.get("required"))
                .extracting(JsonNode::asString)
                .containsExactlyInAnyOrder("body", "citations");
        assertThat(schema.get("properties").propertyNames()).containsExactlyInAnyOrder("body", "citations");
        assertThat(schema.get("additionalProperties").asBoolean()).isFalse();
        assertIds(schema.get("properties").get("citations"), 1);
        assertThat(schema.get("properties").get("body").get("maxLength").asInt())
                .isEqualTo(BoardFeedbackReply.MAX_BODY);
    }

    /** The instructions show the model one reply. Its fields are the ones that the check accepts. */
    @Test
    void shouldShowTheModelAReplyOfTheSameFields() {
        var examples = BoardFeedbackHandler.SYSTEM
                .lines()
                .filter(line -> line.startsWith("{"))
                .map(line -> new ObjectMapper().readTree(line.replace(", ...]", "]")))
                .toList();

        assertThat(examples)
                .singleElement()
                .satisfies(example -> assertThat(example.propertyNames())
                        .containsExactlyInAnyOrderElementsOf(BoardFeedbackReply.FIELDS));
    }

    private static void assertIds(JsonNode ids, int minItems) {
        assertThat(ids.get("type").asString()).isEqualTo("array");
        assertThat(ids.has("minItems") ? ids.get("minItems").asInt() : 0).isEqualTo(minItems);
        assertThat(ids.get("maxItems").asInt()).isEqualTo(BoardFeedbackReply.MAX_CITATIONS);
        assertThat(ids.get("items").get("type").asString()).isEqualTo("string");
        assertThat(ids.get("items").get("pattern").asString()).isEqualTo(UUID_PATTERN);
    }
}
