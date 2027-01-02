package de.tum.cit.aet.hephaestus.learning.version.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.context.entities.items.evidence.CitationCapabilities;
import de.tum.cit.aet.hephaestus.learning.contract.ReadNeed;
import java.util.List;

@JsonInclude(JsonInclude.Include.ALWAYS)
public record ReadSourceOptionDTO(String source, String label, List<ReadNeed> needs, CitationCapabilities citation) {
    public ReadSourceOptionDTO {
        needs = List.copyOf(needs);
    }
}
