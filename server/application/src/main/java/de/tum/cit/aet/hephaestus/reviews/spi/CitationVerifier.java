package de.tum.cit.aet.hephaestus.reviews.spi;

import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import java.util.Set;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;

/** Kind-specific citation and claim-basis checks. Core performs the generic checks itself.
 * This port keeps provider implementations outside the review pipeline, which cannot import adapter types. */
public interface CitationVerifier {
    Set<ItemKind> kinds();

    /**
     * Checks captured side, commit and change-basis references, and names the element that each citation of a team
     * version cites. No refusal means verified.
     */
    CitationVerdict verify(CitationCheck check);

    /** The captured change whose complete list of files can establish applicability. */
    default @Nullable SourceKind changeSource(ItemKind item) {
        return null;
    }

    /** The surrounding repository whose search can support an absence. */
    default @Nullable SourceKind searchSource(ItemKind item) {
        return null;
    }

    /** Whether this problem needs a citation to changed work. */
    default boolean requiresChangeWitness(CitationCheck check) {
        return false;
    }

    enum Authorship {
        NOT_APPLICABLE,
        BY_PERSON,
        BY_OTHER
    }

    /** Who wrote the first cited words. The reader supplies only records verified against the current copy. */
    default Authorship authorship(
            ItemKind item, EvidenceCitation first, long person, Function<String, @Nullable String> record) {
        return Authorship.NOT_APPLICABLE;
    }

    /** The captured label of the writer at this occurrence, where the source names one. */
    default @Nullable String writerLabel(
            EvidenceCitation citation, int offset, Function<String, @Nullable String> record) {
        return null;
    }

    default String authorCorrection() {
        return "Put a quote by the person under review first.";
    }

    /** Whether a verified citation shows a changed line or a changed file's heading when it has no text lines. */
    default boolean hasChangedWork(CitationCheck check) {
        return hasChangedLine(check);
    }

    /** Whether any verified citation intersects a line that the pinned change adds or removes. */
    default boolean hasChangedLine(CitationCheck check) {
        return false;
    }
}
