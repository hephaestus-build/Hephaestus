package de.tum.cit.aet.hephaestus.reviews.practices.spi;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.work.evidence.CitationSide;
import de.tum.cit.aet.hephaestus.work.evidence.ElementAnchor;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import org.jspecify.annotations.Nullable;

/** A cited place. Only the server sets {@code verification} and {@code anchor}, when it admits the citation. */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record EvidenceCitation(
        SourceKind sourceKind,
        String sourcePath,
        String path,
        @Nullable CitationSide side,
        @Nullable String commit,
        int startLine,
        int endLine,
        String quote,
        @Nullable CitationProof verification,
        @Nullable ElementAnchor anchor) {

    public EvidenceCitation withAnchor(ElementAnchor anchor) {
        return new EvidenceCitation(
                sourceKind, sourcePath, path, side, commit, startLine, endLine, quote, verification, anchor);
    }
}
