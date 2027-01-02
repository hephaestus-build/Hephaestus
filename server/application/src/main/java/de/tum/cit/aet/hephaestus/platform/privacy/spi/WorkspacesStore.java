package de.tum.cit.aet.hephaestus.platform.privacy.spi;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;
import tools.jackson.databind.JsonNode;

/**
 * A store of a table that opens only with its workspace bound, and that finds the person by an identity. Each operation
 * visits every workspace of the organization of the request, also one that the person left. The key of the store names
 * the workspace.
 */
@OwnerScope.StoredOwnerOperation
public class WorkspacesStore implements PersonDataCatalog.Store {
    private final ActorPlaces places;
    private final PersonDataCatalog.Store rows;

    public WorkspacesStore(ActorPlaces places, PersonDataCatalog.Store rows) {
        if (rows instanceof HoldsWorkspaceRows || rows instanceof TellsReaders || rows instanceof StillMatchingErasure)
            throw new IllegalArgumentException(
                    "A store of workspaces only selects, exports and erases: " + rows.store());
        this.places = places;
        this.rows = rows;
    }

    @Override
    public String store() {
        return rows.store();
    }

    @Override
    public boolean selectionMustStayUnchanged() {
        return rows.selectionMustStayUnchanged();
    }

    @Override
    public boolean reapplyOnRetry() {
        return rows.reapplyOnRetry();
    }

    @Override
    public PersonDataSelection select(PersonScope person) {
        return find(() -> rows.select(person));
    }

    @Override
    public PersonDataSelection left(PersonScope person) {
        return find(() -> rows.left(person));
    }

    private PersonDataSelection find(Supplier<PersonDataSelection> search) {
        var found = new ArrayList<PersonDataSelection.RowKey>();
        places.inOwnWorkspaces(workspace -> found.addAll(search.get().rows()));
        return new PersonDataSelection(found);
    }

    @Override
    public List<JsonNode> export(PersonDataSelection selection, PersonScope frozenScope) {
        var exported = new ArrayList<JsonNode>();
        places.inOwnWorkspaces(workspace -> {
            var here = selection.inWorkspace(workspace);
            if (!here.rows().isEmpty()) exported.addAll(rows.export(here, frozenScope));
        });
        return List.copyOf(exported);
    }

    @Override
    public long erase(PersonDataSelection selection, PersonScope frozenScope) {
        long[] erased = {0};
        places.inOwnWorkspaces(workspace -> erased[0] += rows.erase(selection.inWorkspace(workspace), frozenScope));
        return erased[0];
    }
}
