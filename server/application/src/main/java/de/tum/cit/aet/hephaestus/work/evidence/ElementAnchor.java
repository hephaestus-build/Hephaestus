package de.tum.cit.aet.hephaestus.work.evidence;

/**
 * The element of a submitted team version that one citation names, as the server read it when it admitted the
 * citation. The model never supplies it. It holds only for its own version: the same element id in another version
 * proves nothing.
 *
 * @param versionId the submitted version, as the result's item version names it
 * @param snapshotKey the snapshot that the citation's path names
 * @param elementId the element's id within that snapshot
 * @param kind the element's kind, as the indexer stored it
 * @param labelAtCapture the element's label in this version, kept when a later version renames the element
 */
public record ElementAnchor(
        String versionId, String snapshotKey, String elementId, String kind, String labelAtCapture) {

    /** Whether a citation of this source names an element: every source of submitted work does (ADR 0165). */
    public static boolean required(SourceKind source) {
        return source.value().startsWith("team.work.") || source.value().startsWith("design.work.");
    }
}
