package de.tum.cit.aet.hephaestus.practices.practice;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackMode;
import de.tum.cit.aet.hephaestus.practices.practice.feedbackmode.FeedbackModeResolver;
import de.tum.cit.aet.hephaestus.practices.spi.ConversationPracticeQuery;
import de.tum.cit.aet.hephaestus.practices.spi.WorkspaceReviewDefaultsProvider;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionService;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ConversationPracticeQueryService implements ConversationPracticeQuery {
    private final PracticeRepository practices;
    private final PracticeVersionService versions;
    private final WorkspaceReviewDefaultsProvider defaults;

    @Override
    @Transactional(readOnly = true)
    public List<ConversationPractice> current(long workspaceId) {
        var mode = defaults.rawDefaultFeedbackMode(workspaceId);
        return practices.findAllForCatalog(workspaceId).stream()
                .filter(practice ->
                        practice.getGroup() == null || practice.getGroup().isShownToPeople())
                .filter(practice -> FeedbackModeResolver.effectiveModeOf(practice, mode) != FeedbackMode.OFF)
                .map(practice -> new ConversationPractice(
                        practice.getSlug(), versions.definitionOf(practice.getCurrentVersion())))
                .toList();
    }
}
