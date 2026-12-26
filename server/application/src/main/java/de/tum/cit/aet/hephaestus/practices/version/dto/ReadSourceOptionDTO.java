package de.tum.cit.aet.hephaestus.practices.version.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.practices.contract.ReadNeed;
import de.tum.cit.aet.hephaestus.work.evidence.CitationCapabilities;
import java.util.List;

@JsonInclude(JsonInclude.Include.ALWAYS)
public record ReadSourceOptionDTO(String source, String label, List<ReadNeed> needs, CitationCapabilities citation) {
    public ReadSourceOptionDTO {
        needs = List.copyOf(needs);
    }
}
