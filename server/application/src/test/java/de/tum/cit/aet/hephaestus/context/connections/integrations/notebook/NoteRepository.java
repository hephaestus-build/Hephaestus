package de.tum.cit.aet.hephaestus.context.connections.integrations.notebook;

import de.tum.cit.aet.hephaestus.context.connections.integrations.Events.Step;
import de.tum.cit.aet.hephaestus.context.connections.integrations.SyncRun.ConfirmedRemoval;
import de.tum.cit.aet.hephaestus.context.connections.integrations.SyncRun.Saved;
import java.util.Optional;

interface NoteRepository extends NoteEvents.Changes {
    Optional<Note> lock(String id);

    void put(Note note);

    void remove(ConfirmedRemoval item);

    @Override
    default void save(Step step, Note note) {
        step.requireActive();
        save(note);
    }

    default Saved save(Note note) {
        var existing = lock(note.id());
        if (existing.isPresent()) {
            var old = existing.orElseThrow();
            if (!old.author().equals(note.author())) throw new IllegalStateException("Note author changed");
            if (old.changed().isAfter(note.changed())) return Saved.STALE;
            if (old.equals(note)) return Saved.UNCHANGED;
        }
        put(note);
        return Saved.STORED;
    }
}
