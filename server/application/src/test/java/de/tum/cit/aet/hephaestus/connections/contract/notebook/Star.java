package de.tum.cit.aet.hephaestus.connections.contract.notebook;

import static de.tum.cit.aet.hephaestus.connections.contract.ActionHandler.FindResult.Missing.ABSENT;
import static de.tum.cit.aet.hephaestus.connections.contract.ActionHandler.UndoResult.REFUSED;
import static de.tum.cit.aet.hephaestus.connections.contract.ActionHandler.UndoResult.UNDONE;
import static de.tum.cit.aet.hephaestus.connections.contract.ActionHandler.UndoResult.UNKNOWN;

import de.tum.cit.aet.hephaestus.connections.contract.ActionHandler;
import de.tum.cit.aet.hephaestus.connections.contract.Requests.ActionClient;
import de.tum.cit.aet.hephaestus.connections.contract.Requests.Change;
import de.tum.cit.aet.hephaestus.connections.contract.Requests.ConnectionClient;
import de.tum.cit.aet.hephaestus.connections.contract.Requests.Read;
import de.tum.cit.aet.hephaestus.connections.contract.Requests.ReadClient;
import java.util.List;
import java.util.Optional;

public final class Star implements ActionHandler.Reversible<String> {
    public static final ReversibleAction<String> BINDING =
            new ReversibleAction<>("star", String.class, Absence.PROVES_NO_EFFECT, new Star());

    public record Key(String note, String marker) {}

    public static final Change<Key, Location> PUT = new Change<>("putStar");
    public static final Read<Key, Optional<Location>> FIND = new Read<>("findStar");
    public static final Change<Location, Boolean> DELETE = new Change<>("deleteStar");

    private static Key key(Action<String, ?> action) {
        return new Key(action.target(), action.marker());
    }

    private static Optional<Location> lookup(Action<String, ? extends ReadClient> action) {
        return action.client().send(FIND, key(action));
    }

    @Override
    public PerformResult perform(Action<String, ActionClient> action) {
        return new Performed(List.of(action.client().send(PUT, key(action))));
    }

    @Override
    public FindResult find(Action<String, ConnectionClient> action) {
        var found = lookup(action);
        return found.isPresent() ? new Performed(List.of(found.orElseThrow())) : ABSENT;
    }

    @Override
    public UndoResult undo(PerformedAction<String, ActionClient> action) {
        var current = lookup(action.original());
        if (current.isEmpty()) return UNDONE;
        if (!action.locations().contains(current.orElseThrow())) return REFUSED;
        return action.client().send(DELETE, current.orElseThrow()) ? UNDONE : UNKNOWN;
    }
}
