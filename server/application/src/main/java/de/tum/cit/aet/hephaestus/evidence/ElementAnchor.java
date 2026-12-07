package de.tum.cit.aet.hephaestus.evidence;

import com.fasterxml.jackson.annotation.JsonAlias;

/**
 * The element of a submitted team version that one citation names, as the server read it when it admitted the
 * citation. The model never supplies it. It holds only for its own version: the same element id in another version
 * proves nothing.
 *
 * @param versionId the submitted version, as the result's item version names it
 * @param snapshotKey the snapshot that the citation's path names
 * @param elementId the element's id within that snapshot
 * @param kind the element's kind, as the indexer stored it
 * @param label the element's label in this version, kept when a later version renames the element
 */
public record ElementAnchor(
        String versionId,
        String snapshotKey,
        String elementId,
        String kind,
        @JsonAlias("labelAtCapture") String label) {

    /** Whether a citation of this source names an element: every team work source does (ADR 0165). */
    public static boolean required(SourceKind source) {
        return source.value().startsWith("team.work.");
    }
}
