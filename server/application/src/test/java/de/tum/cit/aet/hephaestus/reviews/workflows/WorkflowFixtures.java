package de.tum.cit.aet.hephaestus.reviews.workflows;

import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.AboutRole;
import java.util.List;
import java.util.Set;

/** Workflows that are on, as {@link WorkflowsInUse} reads them, for a test without a database. */
public final class WorkflowFixtures {
    private WorkflowFixtures() {}

    /** A Workflow that reads the text of a pull request and asks about its author. */
    public static WorkflowInUse workflow(String key, String... events) {
        return new WorkflowInUse(
                1,
                key,
                key,
                1,
                "pull_request",
                Set.of(events),
                Set.of("text"),
                Set.of(),
                Set.of(AboutRole.AUTHOR),
                true,
                null);
    }

    public static WorkflowInUse onItem(WorkflowInUse one, String itemKind) {
        return new WorkflowInUse(
                one.workspaceId(),
                one.key(),
                one.name(),
                one.versionId(),
                itemKind,
                one.events(),
                one.required(),
                one.relations(),
                one.roles(),
                one.needsModel(),
                one.turnedOffAt());
    }

    public static WorkflowInUse requiring(WorkflowInUse one, String... parts) {
        return new WorkflowInUse(
                one.workspaceId(),
                one.key(),
                one.name(),
                one.versionId(),
                one.itemKind(),
                one.events(),
                Set.of(parts),
                one.relations(),
                one.roles(),
                one.needsModel(),
                one.turnedOffAt());
    }

    public static WorkflowInUse about(WorkflowInUse one, AboutRole... roles) {
        return new WorkflowInUse(
                one.workspaceId(),
                one.key(),
                one.name(),
                one.versionId(),
                one.itemKind(),
                one.events(),
                one.required(),
                one.relations(),
                Set.of(roles),
                one.needsModel(),
                one.turnedOffAt());
    }

    /** The Workflows of each workspace. The test can change the list later. */
    public static WorkflowsInUse inUse(List<WorkflowInUse> stored) {
        var workflows = mock(WorkflowsInUse.class);
        lenient().when(workflows.all(anyLong())).thenReturn(stored);
        return workflows;
    }
}
