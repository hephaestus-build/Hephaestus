package de.tum.cit.aet.hephaestus.practices.contract;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;
import org.jspecify.annotations.Nullable;

@JsonInclude(JsonInclude.Include.ALWAYS)
public record WorkflowMetaDTO(String name, @Nullable String description, List<PhaseDTO> phases, List<String> models) {

    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record PhaseDTO(String title, @Nullable String detail) {}
}
