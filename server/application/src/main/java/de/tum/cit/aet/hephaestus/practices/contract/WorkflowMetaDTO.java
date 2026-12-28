package de.tum.cit.aet.hephaestus.practices.contract;

import java.util.List;
import org.jspecify.annotations.Nullable;

public record WorkflowMetaDTO(String name, List<PhaseDTO> phases, List<String> models) {

    public record PhaseDTO(String title, @Nullable String detail) {}
}
