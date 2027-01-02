package de.tum.cit.aet.hephaestus.reviews.privacy.adapter;

import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import org.springframework.modulith.NamedInterface;

/** The owner of a note keeps its decision when the text must go. The caller holds the workspace context fence. */
@NamedInterface(name = "spi", propagate = false)
public interface ReviewNotes {
    @NamedInterface(name = "spi", propagate = false)
    interface Note {
        UUID getId();

        String getWords();
    }

    String table();

    Stream<String> authoredWords(long workspaceId, long account);

    Stream<Note> notes(long workspaceId);

    int eraseWords(long workspaceId, List<UUID> ids);
}
