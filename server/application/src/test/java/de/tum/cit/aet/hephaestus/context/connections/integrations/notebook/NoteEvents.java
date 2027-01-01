package de.tum.cit.aet.hephaestus.context.connections.integrations.notebook;

import de.tum.cit.aet.hephaestus.context.connections.integrations.Events.Event;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Events.EventHandler;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Events.EventSteps;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Events.Step;
import de.tum.cit.aet.hephaestus.context.connections.integrations.SyncRun.Found;
import de.tum.cit.aet.hephaestus.context.connections.integrations.SyncRun.Gone;
import de.tum.cit.aet.hephaestus.context.connections.integrations.SyncRun.Refused;
import de.tum.cit.aet.hephaestus.context.connections.integrations.SyncRun.Unavailable;
import java.util.Optional;

record NoteEvents(Changes notes) implements EventHandler<String> {
    interface Changes {
        Optional<String> revision(String id);

        void save(Step step, Note note);

        void delete(Step step, String id, Optional<String> revision);
    }

    @Override
    public void handle(Event<String> event, EventSteps steps) {
        String id = event.body();
        var revision = notes.revision(id);
        switch (event.client().send(Notes.GET, id)) {
            case Found<Note> note -> {
                if (!id.equals(note.id()) || !id.equals(note.value().id()))
                    throw new IllegalStateException("Wrong note");
                steps.write("save", step -> notes.save(step, note.value()));
            }
            case Gone<Note> gone -> {
                if (!id.equals(gone.id())) throw new IllegalStateException("Wrong deletion");
                steps.write("delete", step -> notes.delete(step, id, revision));
            }
            case Refused<Note> refused -> throw new IllegalStateException("Recheck book access");
            case Unavailable<Note> unavailable -> throw new IllegalStateException("Retry note lookup");
        }
    }
}
