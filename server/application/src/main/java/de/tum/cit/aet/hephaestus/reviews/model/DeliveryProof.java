package de.tum.cit.aet.hephaestus.reviews.model;

import de.tum.cit.aet.hephaestus.reviews.spi.RawObservationAccess;
import java.util.List;
import tools.jackson.databind.JsonNode;

/** The proof that a {@link DeliveryResult} keeps, for the Reviews check of a new delivery alone. */
@RawObservationAccess
public final class DeliveryProof {
    private DeliveryProof() {}

    /**
     * The citations of the result's own evidence, open questions and example, as {@link Result#citations()} gave
     * them.
     */
    public static List<JsonNode> citations(DeliveryResult result) {
        return result.citations();
    }
}
