package de.tum.cit.aet.hephaestus.reviews.agent.proxy.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.CitationProof;
import de.tum.cit.aet.hephaestus.work.evidence.CitationSide;
import org.jspecify.annotations.Nullable;

@JsonInclude(JsonInclude.Include.ALWAYS)
public record ProjectedCitationDTO(
        String sourceKind,
        @Nullable String sourcePath,
        @Nullable String path,
        @Nullable CitationSide side,
        @Nullable String commit,
        @Nullable Integer startLine,
        @Nullable Integer endLine,
        @Nullable String quote,
        @Nullable CitationProof verification,
        int index,
        boolean anchorable) {}
