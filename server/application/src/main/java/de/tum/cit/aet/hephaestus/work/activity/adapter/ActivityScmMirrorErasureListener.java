package de.tum.cit.aet.hephaestus.work.activity.adapter;

import de.tum.cit.aet.hephaestus.work.activity.ActivityEventRepository;
import de.tum.cit.aet.hephaestus.work.contract.ScmMirrorErasedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** The repository FK can already be null. The importing connection stays known until erasure. */
@Component
public class ActivityScmMirrorErasureListener {

    private final ActivityEventRepository activityEventRepository;

    public ActivityScmMirrorErasureListener(ActivityEventRepository activityEventRepository) {
        this.activityEventRepository = activityEventRepository;
    }

    @EventListener
    @Transactional
    public void onScmMirrorErased(ScmMirrorErasedEvent event) {
        Long connectionId = event.connectionId();
        if (connectionId == null) {
            activityEventRepository.deleteAllByWorkspaceId(event.workspaceId());
        } else {
            activityEventRepository.deleteForConnection(event.workspaceId(), connectionId);
        }
    }
}
