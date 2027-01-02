package de.tum.cit.aet.hephaestus.ai.usage;

import com.fasterxml.jackson.annotation.JsonFormat;
import de.tum.cit.aet.hephaestus.ai.models.LlmPriceSnapshot;
import java.math.BigDecimal;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/**
 * A frozen price as a run stores it, opaque to the run. Rates are JSON strings, so a per-1M rate never passes through a
 * binary64. {@link #read} never throws: billing reads it inside a per-turn transaction, and a throw would leave the
 * attempt unbilled.
 */
public final class LlmPriceJson {

    private static final Logger log = LoggerFactory.getLogger(LlmPriceJson.class);
    private static final ObjectMapper MAPPER = JsonMapper.builder()
            .withConfigOverride(
                    BigDecimal.class, rates -> rates.setFormat(JsonFormat.Value.forShape(JsonFormat.Shape.STRING)))
            .build();

    private LlmPriceJson() {}

    public static JsonNode write(LlmPriceSnapshot price) {
        return MAPPER.valueToTree(price);
    }

    /** The price that {@link #write} stored; empty when there is none or it cannot be read. */
    public static Optional<LlmPriceSnapshot> read(@Nullable JsonNode price) {
        if (price == null || !price.isObject()) return Optional.empty();
        try {
            return Optional.of(MAPPER.treeToValue(price, LlmPriceSnapshot.class));
        } catch (JacksonException unreadable) {
            // The class only: a parser message can quote the stored price.
            log.warn("Unreadable frozen price: {}", unreadable.getClass().getSimpleName());
            return Optional.empty();
        }
    }

    public static boolean isPrice(@Nullable JsonNode price) {
        return read(price).isPresent();
    }
}
