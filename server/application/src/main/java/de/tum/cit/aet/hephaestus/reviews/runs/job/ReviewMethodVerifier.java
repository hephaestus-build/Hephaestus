package de.tum.cit.aet.hephaestus.reviews.runs.job;

import de.tum.cit.aet.hephaestus.ai.models.run.model.ModelPin;
import de.tum.cit.aet.hephaestus.ai.models.run.model.ModelRoute;
import de.tum.cit.aet.hephaestus.ai.models.run.model.PracticeModelPurpose;
import de.tum.cit.aet.hephaestus.ai.models.run.model.RunModelAdmission;
import de.tum.cit.aet.hephaestus.reviews.requests.PracticeReviewProperties;
import de.tum.cit.aet.hephaestus.reviews.requests.job.ReviewJobStateConflictException;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewAssignmentSnapshot;
import de.tum.cit.aet.hephaestus.reviews.workflows.spi.FrozenModel;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;

@Component
@RequiredArgsConstructor
public class ReviewMethodVerifier {
    private final RunModelAdmission models;
    private final PracticeReviewProperties properties;

    public FrozenModel freeze(ModelRoute route) {
        return freeze(route, models.pin(route));
    }

    @Nullable
    public FrozenModel freezeIfAvailable(ModelRoute route) {
        return models.pinIfAvailable(route).map(model -> freeze(route, model)).orElse(null);
    }

    private FrozenModel freeze(ModelRoute route, ModelPin model) {
        var ref = route.target();
        if (ref.scope() == null || ref.modelId() == null)
            throw new IllegalStateException("The selected model has no durable identity");
        var nodes = JsonNodeFactory.instance;
        var options = new LinkedHashMap<String, JsonNode>();
        if (model.contextWindow() != null) options.put("contextWindow", nodes.numberNode(model.contextWindow()));
        if (model.maxOutputTokens() != null) options.put("maxOutputTokens", nodes.numberNode(model.maxOutputTokens()));
        if (properties.samplingTemperature() != null)
            options.put("temperature", nodes.numberNode(properties.samplingTemperature()));
        options.put("practiceOutputTokens", nodes.numberNode(properties.practiceOutputTokens()));
        return new FrozenModel(
                ref.scope().name().toLowerCase(Locale.ROOT) + ":" + ref.modelId(),
                model.protocol(),
                model.upstreamModelId(),
                model.reasoningEffort() == null
                        ? null
                        : model.reasoningEffort().name().toLowerCase(Locale.ROOT),
                options);
    }

    /**
     * Requires that the route still gives the review model that each assigned practice pinned. The method of a practice
     * that names no model pins none, so any model may serve its review.
     */
    public void requireReviewModel(List<ReviewAssignmentSnapshot> assigned, ModelRoute route) {
        var current = freeze(route);
        for (var assignment : assigned) {
            var pinned = assignment.practice().method().models();
            if (pinned.isEmpty()) continue;
            var expected = pinned.stream()
                    .filter(model -> model.slot().equals(PracticeModelPurpose.REVIEW_AGENT.slot()))
                    .findFirst()
                    .orElseThrow(() ->
                            new ReviewJobStateConflictException("The pinned method is missing a required model slot"));
            if (!current.equals(expected.model()))
                throw new ReviewJobStateConflictException(
                        "The configured model or judgment options changed after the review was pinned");
        }
    }
}
