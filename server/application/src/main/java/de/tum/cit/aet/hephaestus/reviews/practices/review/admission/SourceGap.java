package de.tum.cit.aet.hephaestus.reviews.practices.review.admission;

import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import java.util.List;

/**
 * The source whose capture left part of it out, so admission withheld a result that speaks for all of it.
 *
 * @param codes the limitation codes that the capture names, or none when it is partial without naming one
 * @param declared whether the practice declares the source it was withheld for
 */
public record SourceGap(SourceKind source, List<String> codes, boolean declared) {

    public SourceGap {
        codes = codes.stream().distinct().toList();
    }

    /** The codes for a message, in brackets after a space, or nothing when the capture names none. */
    String named() {
        return codes.isEmpty() ? "" : " (" + String.join(", ", codes) + ")";
    }
}
