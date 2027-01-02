package de.tum.cit.aet.hephaestus.reviews.checks.spi;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceKind;
import de.tum.cit.aet.hephaestus.context.entities.items.evidence.CitationSide;
import de.tum.cit.aet.hephaestus.context.evidence.ElementAnchor;
import de.tum.cit.aet.hephaestus.platform.security.CredentialForm;
import de.tum.cit.aet.hephaestus.reviews.evidence.spi.CitationProof;
import de.tum.cit.aet.hephaestus.reviews.evidence.spi.QuoteWriters;
import org.jspecify.annotations.Nullable;

/**
 * A cited place. Only the server sets {@code verification} and {@code anchor}, when it admits the citation.
 *
 * @param startLine 0 when the quote has no line in the file, such as a removed line, and then {@code endLine} is 0 too
 * @param itemId the quoted item when it is not the item of the check; only the server sets it
 * @param writers whose words the quote has, when the read names them; only the server sets it
 */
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
        @Nullable ElementAnchor anchor,
        @Nullable String change,
        @Nullable String by,
        @Nullable String call,
        @JsonIgnore @Nullable Long itemId,
        @JsonIgnore @Nullable QuoteWriters writers) {

    public EvidenceCitation(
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
        this(
                sourceKind,
                sourcePath,
                path,
                side,
                commit,
                startLine,
                endLine,
                quote,
                verification,
                anchor,
                null,
                null,
                null,
                null,
                null);
    }

    public EvidenceCitation located(@Nullable String change, @Nullable String by, @Nullable String call) {
        return new EvidenceCitation(
                sourceKind,
                sourcePath,
                path,
                side,
                commit,
                startLine,
                endLine,
                quote,
                verification,
                anchor,
                change,
                by,
                call,
                itemId,
                writers);
    }

    /**
     * The quote for a reader outside the server: a key in it is masked. {@link #quote} stays exact, because it is
     * compared with the work.
     */
    public String shownQuote() {
        return CredentialForm.withoutValues(quote);
    }
}
