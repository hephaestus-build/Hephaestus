package de.tum.cit.aet.hephaestus.reviews.handler;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentId;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewSnapshot;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * Stages the inputs of the practices that an attempt runs: the practice catalog, each practice's inputs and the
 * runs of workflow packages. No input holds an earlier result: a review judges the work, not what an earlier review said
 * about it.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ReadyPracticeInputs {
    private final PracticeCatalogInjector catalog;
    private final PracticeScriptInputs inputs;
    private final WorkflowInputs workflows;

    /**
     * Adds the catalog, the inputs and the runs of the {@code ready} practices to {@code staged}.
     *
     * @param record the item's record, read only when a practice runs
     */
    void stage(
            Map<String, byte[]> staged,
            UUID jobId,
            ReviewSnapshot review,
            List<ReviewAssignmentSnapshot> ready,
            Map<ReviewAssignmentId, List<String>> grantedContext,
            Supplier<JsonNode> record,
            Instant startedAt) {
        catalog.inject(staged, ready, grantedContext);
        if (!ready.isEmpty()) {
            var item = record.get();
            for (var assignment : ready) {
                staged.putAll(inputs.stage(review, assignment, item, startedAt));
            }
            workflows.stage(staged, jobId, review, ready);
        }
    }
}
