package de.tum.cit.aet.hephaestus.mentor.agent.job;

import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.delivery.practices.spi.FeedbackReadbackObservedEvent;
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
