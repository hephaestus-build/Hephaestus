package de.tum.cit.aet.hephaestus.context.connections.integrations.notebook;

import static de.tum.cit.aet.hephaestus.context.connections.integrations.ActionHandler.Failure.UNKNOWN;

import de.tum.cit.aet.hephaestus.context.connections.integrations.ActionHandler;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.ActionClient;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Change;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.ConnectionClient;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Read;
import java.util.List;

public final class Archive implements ActionHandler<Notebook.Address> {
    public static final Irreversible<Notebook.Address> BINDING =
            new Irreversible<>("archive", Notebook.Address.class, Absence.INCONCLUSIVE, new Archive());

    public record Command(String id, String key) {}

    public static final Change<Command, Location> ARCHIVE = new Change<>("archiveNote");
    public static final Read<Command, Boolean> APPLIED = new Read<>("archiveRecorded");

    @Override
    public PerformResult perform(Action<Notebook.Address, ActionClient> action) {
        return new Performed(List.of(
                action.client().send(ARCHIVE, new Command(action.target().item(), action.key()))));
    }

    @Override
    public FindResult find(Action<Notebook.Address, ConnectionClient> action) {
        var command = new Command(action.target().item(), action.key());
        return action.client().send(APPLIED, command)
                ? new Performed(List.of(new Location(action.target().item(), "archive")))
                : UNKNOWN;
    }
}
