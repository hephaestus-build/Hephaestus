package de.tum.cit.aet.hephaestus.reviews.evidence.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import de.tum.cit.aet.hephaestus.context.entities.items.evidence.CitationSide;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.EvidencePiece;
import de.tum.cit.aet.hephaestus.platform.security.CredentialForm;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.With;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

@JsonInclude(JsonInclude.Include.ALWAYS)
@NamedInterface(name = "run-records", propagate = false)
public record EvidenceCitationDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String sourceKind,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        String sourcePath,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        String path,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        CitationSide side,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        String commit,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        Integer startLine,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        Integer endLine,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        String quote,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        CitationProofDTO verification,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        @JsonProperty(access = JsonProperty.Access.READ_ONLY)
        @Nullable
        @With
        EvidencePiece piece,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description = "Set when the quote comes from work that the reader cannot open in its tool now")
        @JsonProperty(access = JsonProperty.Access.READ_ONLY)
        @Nullable
        HiddenQuoteDTO hidden) {
    /**
     * The stored quote stays exact, because it is compared with the work. Outside the server, it shows no key.
     * A stored line 0 says that the quote has no line in the file, so it is no line here.
     */
    public EvidenceCitationDTO {
        quote = quote == null ? null : CredentialForm.withoutValues(quote);
        startLine = line(startLine);
        endLine = line(endLine);
    }

    /** The place of a quote without its words, for a reader who cannot open the quoted work. */
    public EvidenceCitationDTO withoutQuote(@Nullable String link) {
        return new EvidenceCitationDTO(
                sourceKind,
                sourcePath,
                path,
                side,
                commit,
                startLine,
                endLine,
                null,
                null,
                null,
                new HiddenQuoteDTO(link));
    }

    private static @Nullable Integer line(@Nullable Integer stored) {
        return stored == null || stored == 0 ? null : stored;
    }
}
