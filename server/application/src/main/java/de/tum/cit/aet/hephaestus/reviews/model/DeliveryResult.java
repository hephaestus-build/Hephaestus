package de.tum.cit.aet.hephaestus.reviews.model;

import de.tum.cit.aet.hephaestus.reviews.spi.RawObservationAccess;
import java.util.ArrayList;
import java.util.List;
import tools.jackson.databind.JsonNode;

/**
 * A result as a new delivery checks it: its {@link #facts()}, and a private copy of the citations of its own evidence,
 * open questions and example. Only Reviews reads that copy, through {@link DeliveryProof}, to verify the proof again.
 * {@link Result#delivery()} makes one from a full record.
 */
@RawObservationAccess
public final class DeliveryResult {
    private final ResultFacts facts;
    private final List<JsonNode> citations;

    DeliveryResult(ResultFacts facts, List<JsonNode> citations) {
        this.facts = facts;
        List<JsonNode> copies = new ArrayList<>();
        for (JsonNode citation : citations) copies.add(citation.deepCopy());
        this.citations = List.copyOf(copies);
    }

    public ResultFacts facts() {
        return facts;
    }

    List<JsonNode> citations() {
        return citations;
    }
}
