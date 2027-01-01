package de.tum.cit.aet.hephaestus.context.connections.integrations.notebook;

import static de.tum.cit.aet.hephaestus.context.connections.integrations.ActionHandler.FindResult.Missing.ABSENT;
import static de.tum.cit.aet.hephaestus.context.connections.integrations.ActionHandler.UndoResult.REFUSED;
import static de.tum.cit.aet.hephaestus.context.connections.integrations.ActionHandler.UndoResult.UNDONE;
import static de.tum.cit.aet.hephaestus.context.connections.integrations.ActionHandler.UndoResult.UNKNOWN;

import de.tum.cit.aet.hephaestus.context.connections.integrations.ActionHandler;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.ActionClient;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Change;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.ConnectionClient;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Read;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.ReadClient;
import java.util.List;
import java.util.Optional;

public final class Star implements ActionHandler.Reversible<Notebook.Address> {
    public static final ReversibleAction<Notebook.Address> BINDING =
            new ReversibleAction<>("star", Notebook.Address.class, Absence.PROVES_NO_EFFECT, new Star());

    public record Key(String note, String marker) {}

    public static final Change<Key, Location> PUT = new Change<>("putStar");
    public static final Read<Key, Optional<Location>> FIND = new Read<>("findStar");
    public static final Change<Location, Boolean> DELETE = new Change<>("deleteStar");

    private static Key key(Action<Notebook.Address, ?> action) {
        return new Key(action.target().item(), action.marker());
    }

    private static Optional<Location> lookup(Action<Notebook.Address, ? extends ReadClient> action) {
        return action.client().send(FIND, key(action));
    }

    @Override
    public PerformResult perform(Action<Notebook.Address, ActionClient> action) {
        return new Performed(List.of(action.client().send(PUT, key(action))));
    }

    @Override
    public FindResult find(Action<Notebook.Address, ConnectionClient> action) {
        var found = lookup(action);
        return found.isPresent() ? new Performed(List.of(found.orElseThrow())) : ABSENT;
    }

    @Override
    public UndoResult undo(PerformedAction<Notebook.Address, ActionClient> action) {
        var current = lookup(action.original());
        if (current.isEmpty()) return UNDONE;
        if (!action.locations().contains(current.orElseThrow())) return REFUSED;
        return action.client().send(DELETE, current.orElseThrow()) ? UNDONE : UNKNOWN;
    }
}
