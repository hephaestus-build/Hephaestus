package de.tum.cit.aet.hephaestus.reviews.privacy.adapter;

import java.util.stream.Stream;
import org.springframework.modulith.NamedInterface;

/** What people wrote about a Finding. An erasure looks for these words in the copies that Hephaestus made. */
@NamedInterface(name = "spi", propagate = false)
public interface ReviewNotes {
    String table();

    Stream<String> authoredWords(long workspaceId, long account);
}
