package de.tum.cit.aet.hephaestus.reviews.handler;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentId;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewSnapshot;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * Stages the inputs of the practices that an attempt runs: the practice catalog and each practice's inputs. No input
 * holds an earlier result: a review judges the work, not what an earlier review said about it.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ReadyPracticeInputs {
    private final PracticeCatalogInjector catalog;
    private final PracticeScriptInputs inputs;

    /**
     * Adds the catalog and the inputs of the {@code ready} practices to {@code staged}.
     *
     * @param item the item's record; null only when no practice runs
     */
    void stage(
            Map<String, byte[]> staged,
            ReviewSnapshot review,
            List<ReviewAssignmentSnapshot> ready,
            Map<ReviewAssignmentId, List<String>> grantedContext,
            @Nullable JsonNode item,
            Instant startedAt) {
        catalog.inject(staged, ready, grantedContext);
        for (var assignment : ready)
            staged.putAll(inputs.stage(
                    review, assignment, Objects.requireNonNull(item, "A practice runs without its item"), startedAt));
    }
}
