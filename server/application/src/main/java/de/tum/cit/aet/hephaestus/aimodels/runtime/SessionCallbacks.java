package de.tum.cit.aet.hephaestus.aimodels.runtime;

import de.tum.cit.aet.hephaestus.agentruns.run.model.ModelRoute;
import java.util.UUID;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

/** A session owner checks current access for each operation, including each purchase. */
public interface SessionCallbacks {
    record Binding(
            long workspace,
            String owner,
            long account,
            long generation,
            String audience,
            @Nullable UUID review,
            @Nullable UUID result) {}

    String kind();

    JsonNode invoke(Binding binding, String op, JsonNode body);

    /** Hold the session and consent locks through charge.apply, in the same transaction. */
    JsonNode pay(Binding binding, String op, Function<ModelRoute, JsonNode> charge);
}
