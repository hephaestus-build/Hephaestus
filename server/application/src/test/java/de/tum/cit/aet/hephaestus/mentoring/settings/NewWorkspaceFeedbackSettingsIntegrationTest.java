package de.tum.cit.aet.hephaestus.mentoring.settings;

import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.WorkspaceCreatedEvent;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.IdempotentListenerIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

class NewWorkspaceFeedbackSettingsIntegrationTest extends BaseIntegrationTest
        implements IdempotentListenerIntegrationTest<NewWorkspaceFeedbackSettings, WorkspaceCreatedEvent> {

    @Autowired
    NewWorkspaceFeedbackSettings listener;

    @Autowired
    WorkspaceRepository workspaces;

    @Autowired
    TransactionTemplate transactions;

    @Override
    public Events<WorkspaceCreatedEvent> newEvents() {
        return new Events<>(withoutSettings(), withoutSettings());
    }

    @Override
    public void deliver(WorkspaceCreatedEvent event) {
        transactions.executeWithoutResult(status -> listener.onWorkspaceCreated(event));
        // A later delivery must keep what an admin chose since.
        if (FeedbackSettingsFixtures.pauseCount(event.workspaceId()) == 0)
            FeedbackSettingsFixtures.pause(event.workspaceId());
    }

    @Override
    public Object stateAfter(Events<WorkspaceCreatedEvent> events) {
        return List.of(state(events.first()), state(events.second()));
    }

    private static List<Object> state(WorkspaceCreatedEvent event) {
        return List.of(
                FeedbackSettingsFixtures.deliveryStatus(event.workspaceId()),
                FeedbackSettingsFixtures.pauseCount(event.workspaceId()));
    }

    private WorkspaceCreatedEvent withoutSettings() {
        var workspace = WorkspaceTestFixtures.activeWorkspace("settings-" + UUID.randomUUID());
        return new WorkspaceCreatedEvent(workspaces.save(workspace).getId());
    }
}
