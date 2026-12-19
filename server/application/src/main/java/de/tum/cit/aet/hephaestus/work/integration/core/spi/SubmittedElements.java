package de.tum.cit.aet.hephaestus.work.integration.core.spi;

import java.util.Collection;
import java.util.List;
import java.util.Map;

/** The elements of a submitted version, as its indexer stored them. */
public interface SubmittedElements {

    /**
     * The elements of {@code version}'s main snapshot that have one of {@code elementIds}, by id, while the version is
     * available by the rule of {@link SubmittedVersions#states}. An id that the snapshot does not hold is absent, and
     * so is every id of a version that is not available. Each element is read from what the indexer stored, never from
     * text that a caller sends. It is team content: this port checks no membership, as for
     * {@link SubmittedVersions#titles}.
     */
    Map<String, Element> elements(long workspaceId, SubmittedVersions.Ref version, Collection<String> elementIds);

    /** One element of a snapshot, as the indexer stored it: its kind, its label and its text lines. */
    record Element(String id, String kind, String label, List<String> text) {}
}
