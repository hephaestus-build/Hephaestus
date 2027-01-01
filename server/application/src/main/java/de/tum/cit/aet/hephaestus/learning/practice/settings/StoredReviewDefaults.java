package de.tum.cit.aet.hephaestus.learning.practice.settings;

import de.tum.cit.aet.hephaestus.learning.contract.FeedbackMode;
import de.tum.cit.aet.hephaestus.learning.practice.settings.PracticeSettingsRepository.StoredDefaults;
import de.tum.cit.aet.hephaestus.learning.spi.WorkspaceReviewDefaults;
import de.tum.cit.aet.hephaestus.learning.spi.WorkspaceReviewDefaultsProvider;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
class StoredReviewDefaults implements WorkspaceReviewDefaultsProvider {

    private final PracticeSettingsRepository settings;

    @Override
    public WorkspaceReviewDefaults forWorkspace(Long workspaceId) {
        return settings.storedDefaults(workspaceId)
                .map(stored -> WorkspaceReviewDefaults.of(stored.getMode(), stored.getWorkCopy()))
                .orElse(WorkspaceReviewDefaults.UNSET);
    }

    @Override
    public @Nullable FeedbackMode rawDefaultFeedbackMode(Long workspaceId) {
        return settings.storedDefaults(workspaceId)
                .map(StoredDefaults::getMode)
                .map(FeedbackMode::valueOf)
                .orElse(null);
    }
}
