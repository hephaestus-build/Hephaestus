package de.tum.cit.aet.hephaestus.accounts.privacy.spi;

import java.util.List;
import java.util.Map;

/** The Outline instance and team whose content was available to a conversation turn. */
public interface OutlinePersonCopyScope {
    record Source(String origin, String team) {}

    record Selection(Map<Long, List<Source>> sources, boolean complete) {}

    Selection selectSources(PersonScope person);

    /**
     * The Outline instance and team of each Outline identity of the person, read from the identities, not from the
     * documents: a tombstone clears a document's person keys, and turns from before the documents were bound to their
     * basis name only these keys.
     */
    List<Source> identitySources(PersonScope person);

    boolean onlyOutline(PersonScope person);
}
