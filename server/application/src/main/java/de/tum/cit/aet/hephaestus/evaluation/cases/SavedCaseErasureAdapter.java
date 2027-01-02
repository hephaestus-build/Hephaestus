package de.tum.cit.aet.hephaestus.evaluation.cases;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.runs.SavedCaseErasure;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** Needs no runtime, unlike {@link CalibrationCleanup}: a server whose runtime is gone still erases its cases. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class SavedCaseErasureAdapter implements SavedCaseErasure {
    private final SavedCaseRepository cases;

    @Override
    public void erase(long workspace, @Nullable String kinds, Long @Nullable [] items) {
        cases.eraseOfWork(workspace, kinds, items);
    }
}
