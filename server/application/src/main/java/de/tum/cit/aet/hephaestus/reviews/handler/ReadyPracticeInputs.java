package de.tum.cit.aet.hephaestus.reviews.handler;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentId;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentSnapshot;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Stages the frozen practice definitions and their granted context. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ReadyPracticeInputs {
    private final PracticeCatalogInjector catalog;

    void stage(
            Map<String, byte[]> staged,
            List<ReviewAssignmentSnapshot> ready,
            Map<ReviewAssignmentId, List<String>> grantedContext) {
        catalog.inject(staged, ready, grantedContext);
    }
}
