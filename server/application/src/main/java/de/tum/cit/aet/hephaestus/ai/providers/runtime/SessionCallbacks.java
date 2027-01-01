package de.tum.cit.aet.hephaestus.ai.providers.runtime;

import de.tum.cit.aet.hephaestus.ai.models.run.model.ModelRoute;
import java.util.function.Function;
import tools.jackson.databind.JsonNode;

/** A session owner checks current access for each operation, including each purchase. */
public interface SessionCallbacks {
    /**
     * Who calls, as the door checked it.
     *
     * @param account the person that the session acts for, or 0 when it acts as Hephaestus
     */
    record Binding(long workspace, String owner, long account, long generation, String audience) {}

    /** The first part of the session's address, or {@code calibration}. */
    String kind();

    JsonNode invoke(Binding binding, String op, JsonNode body);

    /** Hold the session and consent locks through charge.apply, in the same transaction. */
    JsonNode pay(Binding binding, String op, Function<ModelRoute, JsonNode> charge);
}
