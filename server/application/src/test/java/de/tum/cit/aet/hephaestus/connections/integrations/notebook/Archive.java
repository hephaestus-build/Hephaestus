package de.tum.cit.aet.hephaestus.connections.integrations.notebook;

import static de.tum.cit.aet.hephaestus.connections.integrations.ActionHandler.Failure.UNKNOWN;

import de.tum.cit.aet.hephaestus.connections.integrations.ActionHandler;
import de.tum.cit.aet.hephaestus.connections.integrations.Requests.ActionClient;
import de.tum.cit.aet.hephaestus.connections.integrations.Requests.Change;
import de.tum.cit.aet.hephaestus.connections.integrations.Requests.ConnectionClient;
import de.tum.cit.aet.hephaestus.connections.integrations.Requests.Read;
import java.util.List;

public final class Archive implements ActionHandler<String> {
    public static final Irreversible<String> BINDING =
            new Irreversible<>("archive", String.class, Absence.INCONCLUSIVE, new Archive());

    public record Command(String id, String key) {}

    public static final Change<Command, Location> ARCHIVE = new Change<>("archiveNote");
    public static final Read<Command, Boolean> APPLIED = new Read<>("archiveRecorded");

    @Override
    public PerformResult perform(Action<String, ActionClient> action) {
        return new Performed(List.of(action.client().send(ARCHIVE, new Command(action.target(), action.key()))));
    }

    @Override
    public FindResult find(Action<String, ConnectionClient> action) {
        var command = new Command(action.target(), action.key());
        return action.client().send(APPLIED, command)
                ? new Performed(List.of(new Location(action.target(), "archive")))
                : UNKNOWN;
    }
}
