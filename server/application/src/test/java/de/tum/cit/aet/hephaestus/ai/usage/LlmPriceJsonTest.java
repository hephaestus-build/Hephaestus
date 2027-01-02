package de.tum.cit.aet.hephaestus.ai.usage;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.ai.models.LlmPriceSnapshot;
import de.tum.cit.aet.hephaestus.ai.models.UsageFundingSource;
import de.tum.cit.aet.hephaestus.ai.models.spi.UsagePricingState;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/** The rates a turn admission stores, read and written only by AI Models. Billing reads them and must never throw. */
class LlmPriceJsonTest extends BaseUnitTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private static final LlmPriceSnapshot PRICED = new LlmPriceSnapshot(
            UsageFundingSource.WORKSPACE,
            UsagePricingState.PRICED,
            7L,
            11L,
            new BigDecimal("3.500000"),
            new BigDecimal("15.000000"),
            new BigDecimal("0.123456789012345678"),
            new BigDecimal("3.750000"));

    /** The {@code price} of a turn admission as a turn stored it before its rates became opaque to the turn. */
    private static final String STORED = """
            {"fundingSource":"WORKSPACE","pricingState":"PRICED","appliedPriceId":7,"appliedWorkspaceModelId":11,\
            "per1mInputUsd":"3.500000","per1mOutputUsd":"15.000000","per1mCacheReadUsd":"0.123456789012345678",\
            "per1mCacheWriteUsd":"3.750000"}""";

    private static ObjectNode stored() {
        return (ObjectNode) JSON.readTree(STORED);
    }

    /** The node as the database gives it back, where a whole number has no Java width. */
    private static JsonNode afterStorage(JsonNode written) {
        return JSON.readTree(written.toString());
    }

    @Test
    void shouldWriteTheRatesAsATurnStoredThemBefore() {
        assertThat(afterStorage(LlmPriceJson.write(PRICED))).isEqualTo(stored());
    }

    @Test
    void shouldReadStoredRatesWithTheirScale() {
        var price = LlmPriceJson.read(stored()).orElseThrow();

        assertThat(price).isEqualTo(PRICED);
        assertThat(price.per1mInputUsd()).hasToString("3.500000");
        assertThat(price.per1mCacheReadUsd()).hasToString("0.123456789012345678");
    }

    @Test
    void shouldReadAnUnpricedSnapshotAsAPrice() {
        var unpriced = LlmPriceJson.write(LlmPriceSnapshot.unpricedInstance());

        assertThat(LlmPriceJson.read(unpriced)).contains(LlmPriceSnapshot.unpricedInstance());
        assertThat(LlmPriceJson.isPrice(unpriced)).isTrue();
    }

    @Test
    void shouldReadNoPriceWhenTheRatesCannotBeRead() {
        var broken = stored();
        broken.remove("fundingSource");
        broken.put("pricingState", "NOT_A_STATE");

        assertThat(LlmPriceJson.read(broken)).isEmpty();
        assertThat(LlmPriceJson.isPrice(broken)).isFalse();
        assertThat(LlmPriceJson.read(null)).isEmpty();
        assertThat(LlmPriceJson.read(JsonNodeFactory.instance.nullNode())).isEmpty();
        assertThat(LlmPriceJson.read(JsonNodeFactory.instance.stringNode("3.5")))
                .isEmpty();
    }
}
