package de.tum.cit.aet.hephaestus.mentor.job;

import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackReadbackObservedEvent;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import lombok.RequiredArgsConstructor;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class FeedbackRepairWake {
    private final ReviewCompositionResume resume;

    @ApplicationModuleListener
    public void observed(FeedbackReadbackObservedEvent event) {
        resume.resumeComposition(event.workspaceId(), event.reviewId());
    }
}
