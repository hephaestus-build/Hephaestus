package de.tum.cit.aet.hephaestus.mentor.agent.conversation.turn;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.agentruns.catalog.ReasoningEffort;
import de.tum.cit.aet.hephaestus.agentruns.conversation.turn.ConversationTurnAdmission;
import de.tum.cit.aet.hephaestus.agentruns.usage.UsageFundingSource;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/**
 * An admission is read inside the reaper's per-turn transaction, so anything thrown there fails the same row on every
 * later tick: the turn is never billed and its conversation never takes another turn. AI Models' proof of the rates
 * themselves is {@code LlmPriceJsonTest}.
 */
class ConversationTurnAdmissionTest extends BaseUnitTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    /**
     * A row as a turn stored it before its rates became opaque here, with the history fields that the turn service adds
     * beside the admission.
     */
    private static final String STORED = """
            {"model":"gpt-5-mini",\
            "price":{"fundingSource":"WORKSPACE","pricingState":"PRICED","appliedPriceId":7,"appliedWorkspaceModelId":11,\
            "per1mInputUsd":"3.500000","per1mOutputUsd":"15.000000","per1mCacheReadUsd":"0.123456789012345678",\
            "per1mCacheWriteUsd":"3.750000"},\
            "route":{"apiProtocol":"openai-responses","baseUrl":"https://api.example","connectionScope":"WORKSPACE",\
            "connectionId":3,"modelId":5},\
            "contextWindow":200000,"maxOutputTokens":32000,"reasoningEffort":"HIGH",\
            "historyEpoch":4,"situationEntryIds":["a","b"]}""";

    private static ObjectNode stored() {
        return (ObjectNode) JSON.readTree(STORED);
    }

    /** The node as the database gives it back, where a whole number has no Java width. */
    private static JsonNode afterStorage(JsonNode written) {
        return JSON.readTree(written.toString());
    }

    private static boolean anyObject(JsonNode price) {
        return price.isObject();
    }

    @Test
    void shouldReadARowStoredBeforeItsRatesBecameOpaque() {
        var admitted = ConversationTurnAdmission.read(stored(), ConversationTurnAdmissionTest::anyObject)
                .orElseThrow();

        assertThat(admitted.model()).isEqualTo("gpt-5-mini");
        assertThat(admitted.price()).isEqualTo(stored().path("price"));
        assertThat(admitted.route())
                .isEqualTo(new ConversationTurnAdmission.Route(
                        "openai-responses", "https://api.example", UsageFundingSource.WORKSPACE, 3L, 5L));
        assertThat(admitted.contextWindow()).isEqualTo(200_000);
        assertThat(admitted.maxOutputTokens()).isEqualTo(32_000);
        assertThat(admitted.reasoningEffort()).isEqualTo(ReasoningEffort.HIGH);
    }

    @Test
    void shouldWriteTheSameDocumentAsBeforeWithItsRatesUnchanged() {
        var admitted = ConversationTurnAdmission.read(stored(), ConversationTurnAdmissionTest::anyObject)
                .orElseThrow();
        var before = stored();
        before.remove("historyEpoch");
        before.remove("situationEntryIds");

        JsonNode written = admitted.toJson();

        assertThat(afterStorage(written)).isEqualTo(before);
        assertThat(written.path("price").path("per1mCacheReadUsd").isString()).isTrue();
        assertThat(written.path("price").path("per1mInputUsd").asString()).isEqualTo("3.500000");
    }

    @Test
    void shouldReadNoAdmissionWhenAiModelsRefusesItsRates() {
        assertThat(ConversationTurnAdmission.read(stored(), price -> false)).isEmpty();
    }

    @Test
    void shouldReadNoAdmissionWhenItHasNoRates() {
        var missing = stored();
        missing.remove("price");
        var empty = stored();
        empty.putNull("price");

        assertThat(ConversationTurnAdmission.read(missing, ConversationTurnAdmissionTest::anyObject))
                .isEmpty();
        assertThat(ConversationTurnAdmission.read(empty, ConversationTurnAdmissionTest::anyObject))
                .isEmpty();
    }

    @Test
    void shouldReadNoAdmissionWhenTheDocumentCannotBeRead() {
        var broken = stored();
        broken.remove("route");
        var wrongShape = stored();
        wrongShape.put("contextWindow", "wide");

        assertThat(ConversationTurnAdmission.read(broken, ConversationTurnAdmissionTest::anyObject))
                .isEmpty();
        assertThat(ConversationTurnAdmission.read(wrongShape, ConversationTurnAdmissionTest::anyObject))
                .isEmpty();
        assertThat(ConversationTurnAdmission.read(null, ConversationTurnAdmissionTest::anyObject))
                .isEmpty();
        assertThat(ConversationTurnAdmission.read(JsonNodeFactory.instance.stringNode("x"), price -> true))
                .isEmpty();
    }
}
