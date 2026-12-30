package de.tum.cit.aet.hephaestus.reviews.result.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import de.tum.cit.aet.hephaestus.platform.security.CredentialForm;
import de.tum.cit.aet.hephaestus.work.evidence.CitationSide;
import de.tum.cit.aet.hephaestus.work.spi.EvidencePiece;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.With;
import org.jspecify.annotations.Nullable;

@JsonInclude(JsonInclude.Include.ALWAYS)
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
        EvidencePiece piece) {
    /** The stored quote stays exact, because it is compared with the work. Outside the server, it shows no key. */
    public EvidenceCitationDTO {
        quote = quote == null ? null : CredentialForm.withoutValues(quote);
    }
}
