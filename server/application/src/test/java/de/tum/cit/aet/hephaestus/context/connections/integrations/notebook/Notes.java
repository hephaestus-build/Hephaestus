package de.tum.cit.aet.hephaestus.context.connections.integrations.notebook;

import de.tum.cit.aet.hephaestus.context.connections.integrations.IntegrationSync;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Read;
import de.tum.cit.aet.hephaestus.context.connections.integrations.SyncRun;
import de.tum.cit.aet.hephaestus.context.connections.integrations.SyncRun.Answer;
import de.tum.cit.aet.hephaestus.context.connections.integrations.SyncRun.Disposition;
import de.tum.cit.aet.hephaestus.context.connections.integrations.SyncRun.Family;
import de.tum.cit.aet.hephaestus.context.connections.integrations.SyncRun.FullPageRequest;
import de.tum.cit.aet.hephaestus.context.connections.integrations.SyncRun.Page;
import java.util.List;

record Notes(List<String> books, NoteRepository notes) implements IntegrationSync<Note, List<Note>> {
    public static final Read<FullPageRequest, Page<List<Note>>> LIST = new Read<>("listNotes");
    public static final Read<String, Answer<Note>> GET = new Read<>("getNote");

    public Notes {
        books = List.copyOf(books);
    }

    @Override
    public void sync(SyncRun<Note, List<Note>> run) {
        var server = run.client().send(Notebook.SERVER, "");
        if (!server.canListNotes()) throw new IllegalStateException("Server cannot list notes");
        var itemType = run.itemType("notes");
        for (String book : books) {
            var listing = itemType.listing(book, "notes");
            while (!listing.isComplete()) {
                var page = listing.fetchNextPage();
                for (Note note : page.content()) run.write(note, notes::save);
            }
        }
        for (String book : books) {
            for (var missing : itemType.missing(book)) {
                var check = missing.lookup();
                if (check.reason().isPresent()) check.remove(notes::remove);
                else check.save(notes::save);
            }
        }
    }

    static Family<Note> family(List<String> selected) {
        return new Family<>(GET, Note::id, note -> {
            if (!selected.contains(note.book())) return Disposition.OUT_OF_SELECTION;
            return note.published() ? Disposition.KEEP : Disposition.NOT_PUBLISHED;
        });
    }
}
