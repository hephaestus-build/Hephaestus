package de.tum.cit.aet.hephaestus.agentruns.conversation.turn;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import de.tum.cit.aet.hephaestus.agentruns.catalog.ReasoningEffort;
import de.tum.cit.aet.hephaestus.agentruns.usage.UsageFundingSource;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Predicate;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.modulith.NamedInterface;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/**
 * The {@code conversation_turn.admission} document: the model, rates and route of a turn attempt, and the model shape that
 * the turn driver configures the session with. Agent Runs owns it as the persisted input of a scoped attempt. AI Models
 * writes and bills the rates, which stay opaque here. A turn's completion bills from it, also an attempt whose sandbox
 * stopped. {@link #read} never throws: billing runs inside the per-turn transaction, and a throw would leave the attempt
 * unbilled.
 */
@JsonIgnoreProperties({"historyEpoch", "situationEntryIds"})
@NamedInterface(name = "gateway", propagate = false)
public record ConversationTurnAdmission(
        String model,
        JsonNode price,
        Route route,
        @Nullable Integer contextWindow,
        @Nullable Integer maxOutputTokens,
        @Nullable ReasoningEffort reasoningEffort) {

    private static final Logger log = LoggerFactory.getLogger(ConversationTurnAdmission.class);
    private static final ObjectMapper MAPPER = JsonMapper.builder().build();

    public ConversationTurnAdmission {
        Objects.requireNonNull(model, "model");
        Objects.requireNonNull(price, "price");
        Objects.requireNonNull(route, "route");
    }

    /**
     * Where an admitted attempt's model calls go: the same non-secret connection reference a practice review freezes
     * into its config snapshot. The proxy resolves the live credential from it on every call.
     */
    @NamedInterface(name = "gateway", propagate = false)
    public record Route(
            String apiProtocol,
            String baseUrl,
            @Nullable UsageFundingSource connectionScope,
            @Nullable Long connectionId,
            @Nullable Long modelId) {}

    public JsonNode toJson() {
        return MAPPER.valueToTree(this);
    }

    /**
     * The admission a turn carries; empty when it carries none, it cannot be read, or {@code price} refuses its rates.
     * AI Models' check of a price is the one that billing reads it with.
     */
    public static Optional<ConversationTurnAdmission> read(@Nullable JsonNode document, Predicate<JsonNode> price) {
        if (document == null || !document.isObject()) {
            return Optional.empty();
        }
        ConversationTurnAdmission admitted;
        try {
            admitted = MAPPER.treeToValue(document, ConversationTurnAdmission.class);
        } catch (JacksonException unreadable) {
            // The class only: a parser message can quote the stored admission.
            log.warn(
                    "Unreadable conversation turn admission: {}",
                    unreadable.getClass().getSimpleName());
            return Optional.empty();
        }
        return Optional.of(admitted).filter(stored -> price.test(stored.price()));
    }
}
