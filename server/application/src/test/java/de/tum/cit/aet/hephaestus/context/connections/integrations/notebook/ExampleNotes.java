package de.tum.cit.aet.hephaestus.context.connections.integrations.notebook;

import de.tum.cit.aet.hephaestus.context.connections.integrations.AccessRule;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Events.EventHandler;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Events.Step;
import de.tum.cit.aet.hephaestus.context.connections.integrations.IntegrationSync;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemReads;
import de.tum.cit.aet.hephaestus.context.connections.integrations.SyncRun.ConfirmedRemoval;
import de.tum.cit.aet.hephaestus.context.connections.integrations.notebook.Notebook.Visibility;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import javax.sql.DataSource;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Test data for the upstream and the synced data. No permission decisions live here. */
public final class ExampleNotes {
    private final NoteRepository repository;

    public ExampleNotes(Map<String, Note> stored, long revision) {
        repository = new NoteRepository() {
            @Override
            public Optional<Note> lock(String id) {
                return Optional.ofNullable(stored.get(id));
            }

            @Override
            public void put(Note note) {
                stored.put(note.id(), note);
            }

            @Override
            public void remove(ConfirmedRemoval item) {
                if (revision != item.revision()) throw new IllegalStateException("Newer data");
                stored.remove(item.id());
            }

            @Override
            public Optional<String> revision(String id) {
                return Optional.ofNullable(stored.get(id)).map(Note::revision);
            }

            @Override
            public void delete(Step step, String id, Optional<String> expected) {
                step.requireActive();
                if (expected.isPresent() && lock(id).map(Note::revision).equals(expected)) stored.remove(id);
            }
        };
    }

    public IntegrationSync<Note, List<Note>> sync() {
        return new Notes(List.of("first", "second"), repository);
    }

    public EventHandler<String> handler() {
        return new NoteEvents(repository);
    }

    public static AccessRule<Visibility> rule(DataSource dataSource) {
        return new ReadNotes(JdbcClient.create(dataSource));
    }

    public static ItemReads.Source<String, String, Visibility> source(DataSource dataSource) {
        return new ReadNotes(JdbcClient.create(dataSource));
    }
}
