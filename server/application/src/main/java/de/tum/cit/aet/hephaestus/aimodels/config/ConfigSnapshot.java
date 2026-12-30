package de.tum.cit.aet.hephaestus.aimodels.config;

import de.tum.cit.aet.hephaestus.agentruns.config.ModelAssignmentLimits;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModelResolver;
import de.tum.cit.aet.hephaestus.aimodels.catalog.ModelBindingSource;
import de.tum.cit.aet.hephaestus.aimodels.catalog.ResolvedLlmModel;
import de.tum.cit.aet.hephaestus.aimodels.usage.LlmPriceSnapshot;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Frozen non-secret runtime configuration. Credentials and their target URL resolve together live. */
public record ConfigSnapshot(
        int schemaVersion,
        FrozenModel model,
        @Nullable Integer contextWindow,
        @Nullable Integer maxOutputTokens,
        int timeoutSeconds) {
    public static final int SCHEMA_VERSION = 10;

    public ConfigSnapshot {
        Objects.requireNonNull(model, "model");
        if (timeoutSeconds <= 0) throw new IllegalArgumentException("timeoutSeconds must be positive");
        timeoutSeconds = Math.max(timeoutSeconds, ModelAssignmentLimits.MIN_RUN_SECONDS);
    }

    public static ConfigSnapshot from(ModelBindingSource source, LlmModelResolver resolver) {
        return from(source, resolver.resolve(source), resolver.connectionRef(source));
    }

    static ConfigSnapshot from(
            ModelBindingSource source, ResolvedLlmModel resolved, LlmModelResolver.ConnectionRef connection) {
        var model = FrozenModel.from(source, resolved, connection);
        return new ConfigSnapshot(
                SCHEMA_VERSION,
                model,
                resolved.contextWindow(),
                resolved.maxOutputTokens(),
                source.getTimeoutSeconds());
    }

    public ConfigSnapshot withPriceSnapshot(@Nullable LlmPriceSnapshot price) {
        return new ConfigSnapshot(
                schemaVersion, model.withPriceSnapshot(price), contextWindow, maxOutputTokens, timeoutSeconds);
    }

    public JsonNode toJson(ObjectMapper mapper) {
        return mapper.valueToTree(this);
    }

    public static ConfigSnapshot fromJson(JsonNode node, ObjectMapper mapper) {
        Objects.requireNonNull(node, "node");
        int version = node.path("schemaVersion").asInt(-1);
        if (version != SCHEMA_VERSION)
            throw new IllegalStateException("Unsupported runtime config snapshot version: " + version);
        return mapper.convertValue(node, ConfigSnapshot.class);
    }
}
