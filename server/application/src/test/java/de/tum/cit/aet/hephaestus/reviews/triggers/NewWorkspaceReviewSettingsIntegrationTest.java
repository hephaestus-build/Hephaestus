package de.tum.cit.aet.hephaestus.reviews.triggers;

import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.WorkspaceCreatedEvent;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.IdempotentListenerIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

class NewWorkspaceReviewSettingsIntegrationTest extends BaseIntegrationTest
        implements IdempotentListenerIntegrationTest<NewWorkspaceReviewSettings, WorkspaceCreatedEvent> {

    private final Set<Long> delivered = new HashSet<>();

    @Autowired
    NewWorkspaceReviewSettings listener;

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
        if (!delivered.add(event.workspaceId())) return;
        // A later delivery must keep what an admin chose since.
        PostgreSQLTestContainer.ownerJdbc()
                .update(
                        "UPDATE review_settings SET version=version+1, review_scope_people='SELECTED' WHERE workspace_id=? AND version=0",
                        event.workspaceId());
    }

    @Override
    public Object stateAfter(Events<WorkspaceCreatedEvent> events) {
        return List.of(state(events.first()), state(events.second()));
    }

    private static Object state(WorkspaceCreatedEvent event) {
        return PostgreSQLTestContainer.ownerJdbc()
                .queryForMap(
                        "SELECT version, review_scope_people, review_scope_repositories FROM review_settings WHERE workspace_id=?",
                        event.workspaceId());
    }

    private WorkspaceCreatedEvent withoutSettings() {
        var workspace = WorkspaceTestFixtures.activeWorkspace("settings-" + UUID.randomUUID());
        return new WorkspaceCreatedEvent(workspaces.save(workspace).getId());
    }
}
