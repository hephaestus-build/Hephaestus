package de.tum.cit.aet.hephaestus.platform.privacy.spi;

import java.util.Collection;
import java.util.function.LongConsumer;
import org.springframework.jdbc.core.JdbcOperations;

/** For a test that reads one organization as a role that row security does not restrict. It changes no binding. */
public record InPlaceActorPlaces(JdbcOperations jdbc) implements ActorPlaces {
    @Override
    public void inOrganizations(LongConsumer visit) {
        visit.accept(1);
    }

    @Override
    public void inWorkspaces(WorkspaceVisit visit) {
        jdbc.queryForList("SELECT id FROM public.workspace ORDER BY id", Long.class)
                .forEach(workspace -> visit.accept(1, workspace));
    }

    @Override
    public void inOwnWorkspaces(LongConsumer visit) {
        inWorkspaces((organization, workspace) -> visit.accept(workspace));
    }

    @Override
    public void inOwnWorkspaces(Collection<Long> workspaces, LongConsumer visit) {
        workspaces.forEach(visit::accept);
    }

    @Override
    public void inNoWorkspace(Runnable visit) {
        visit.run();
    }
}
