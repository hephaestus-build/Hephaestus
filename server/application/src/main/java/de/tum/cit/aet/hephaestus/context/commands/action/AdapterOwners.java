package de.tum.cit.aet.hephaestus.context.commands.action;

import java.util.Map;
import java.util.Objects;

/** Asks the adapter of each kind. */
record AdapterOwners(Map<ActionKind, ActionAdapter> adapters) implements ActionOwners {
    @Override
    public void hold(ActionRef action) {
        adapter(action.kind()).holdOwner(action);
    }

    @Override
    public void ended(ActionEnded ended) {
        adapter(ended.kind()).ended(ended);
    }

    private ActionAdapter adapter(ActionKind kind) {
        return Objects.requireNonNull(adapters.get(kind));
    }
}
