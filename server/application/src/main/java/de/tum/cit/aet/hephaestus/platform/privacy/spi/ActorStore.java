package de.tum.cit.aet.hephaestus.platform.privacy.spi;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.function.ToLongFunction;
import java.util.function.UnaryOperator;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

/**
 * A store of what an account did for a workspace: the row names the account as the one who acted. An instance admin can
 * act in every organization, so each operation of this store visits every organization that the account can have acted
 * in. An account of another organization than the first one acts only in its own.
 *
 * <p>Wrap only a store that finds its rows by the exact id of the account. A store that finds a person by an identity, a
 * name or a text stays in the organization of the request.
 *
 * <p>Each visit runs without the binding of the person. A table that needs a workspace then refuses the query, and does
 * not answer with no rows: use {@link #inWorkspaces} for it.
 */
@OwnerScope.StoredOwnerOperation
public class ActorStore implements PersonDataCatalog.Store {
    private final PersonDataCatalog.Store rows;
    private final Consumer<Visit> visits;
    private final @Nullable ToLongFunction<PersonScope> erasure;

    private ActorStore(
            PersonDataCatalog.Store rows, Consumer<Visit> visits, @Nullable ToLongFunction<PersonScope> erasure) {
        if (rows instanceof HoldsWorkspaceRows || rows instanceof TellsReaders || rows instanceof StillMatchingErasure)
            throw new IllegalArgumentException("An actor store only selects, exports and erases: " + rows.store());
        this.rows = rows;
        this.visits = visits;
        this.erasure = erasure;
    }

    /** For a table that the organization alone scopes. */
    public static ActorStore inOrganizations(ActorPlaces places, PersonDataCatalog.Store rows) {
        return new ActorStore(
                rows,
                visit -> places.inOrganizations(organization -> visit.at(organization, UnaryOperator.identity())),
                null);
    }

    /** For a table whose rows, or the rows that it is joined to, need a workspace. Its key names the workspace. */
    public static ActorStore inWorkspaces(ActorPlaces places, PersonDataCatalog.Store rows) {
        return new ActorStore(rows, workspacesOf(places), null);
    }

    /**
     * For a table that the application can read and not update.
     *
     * @param erasure clears the account that is bound, in all organizations at once, and returns the number of rows
     */
    public static ActorStore inWorkspaces(
            ActorPlaces places, PersonDataCatalog.Store rows, ToLongFunction<PersonScope> erasure) {
        return new ActorStore(rows, workspacesOf(places), erasure);
    }

    /** A policy can show the rows of the whole organization in each of its workspaces. A visit takes only its own. */
    private static Consumer<Visit> workspacesOf(ActorPlaces places) {
        return visit -> places.inWorkspaces(
                (organization, workspace) -> visit.at(organization, selection -> selection.inWorkspace(workspace)));
    }

    private interface Visit {
        /** @param own keeps the rows that belong to this visit */
        void at(long organization, UnaryOperator<PersonDataSelection> own);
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
    public PersonDataSelection select(PersonScope person) {
        return find(() -> rows.select(person));
    }

    @Override
    public PersonDataSelection left(PersonScope person) {
        return find(() -> rows.left(person));
    }

    private PersonDataSelection find(Supplier<PersonDataSelection> search) {
        var found = new ArrayList<PersonDataSelection.RowKey>();
        visits.accept((organization, own) ->
                found.addAll(own.apply(search.get()).foundIn(organization).rows()));
        return new PersonDataSelection(found);
    }

    @Override
    public List<JsonNode> export(PersonDataSelection selection, PersonScope frozenScope) {
        var exported = new ArrayList<JsonNode>();
        visits.accept((organization, own) -> {
            var here = own.apply(selection.of(organization));
            if (!here.rows().isEmpty()) exported.addAll(rows.export(here, frozenScope));
        });
        return List.copyOf(exported);
    }

    @Override
    public long erase(PersonDataSelection selection, PersonScope frozenScope) {
        if (erasure != null) return erasure.applyAsLong(frozenScope);
        long[] erased = {0};
        visits.accept(
                (organization, own) -> erased[0] += rows.erase(own.apply(selection.of(organization)), frozenScope));
        return erased[0];
    }
}
