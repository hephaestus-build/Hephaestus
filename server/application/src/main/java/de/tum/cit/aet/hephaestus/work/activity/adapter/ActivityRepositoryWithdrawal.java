package de.tum.cit.aet.hephaestus.work.activity.adapter;

import de.tum.cit.aet.hephaestus.work.activity.ActivityEventRepository;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryHoldings;
import de.tum.cit.aet.hephaestus.workspaces.event.RepositoryWithdrawnFromWorkspaceEvent;
import java.util.Collection;
import java.util.List;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Removes the Activity a workspace recorded from a repository it had to give up. */
@Component
public class ActivityRepositoryWithdrawal implements RepositoryHoldings {

    private final ActivityEventRepository activityEvents;

    public ActivityRepositoryWithdrawal(ActivityEventRepository activityEvents) {
        this.activityEvents = activityEvents;
    }

    @EventListener
    @Transactional(propagation = Propagation.MANDATORY)
    public void onWithdrawn(RepositoryWithdrawnFromWorkspaceEvent event) {
        if (!event.repositoryIds().isEmpty()) {
            activityEvents.deleteByWorkspaceIdAndRepositoryIds(
                    event.workspaceId(), event.connectionId(), event.repositoryIds());
        }
    }

    /** A workspace that stopped monitoring the repository still holds the Activity it recorded before. */
    @Override
    @Transactional(readOnly = true)
    public List<Long> workspacesHolding(Collection<Long> repositoryIds) {
        return repositoryIds.isEmpty() ? List.of() : activityEvents.findWorkspaceIdsByRepositoryIds(repositoryIds);
    }
}
