package de.tum.cit.aet.hephaestus.evaluation.traces.dto;

import java.util.List;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

public record WorkflowMetaDTO(
        @NonNull String name,
        @NonNull List<PhaseDTO> phases,
        @NonNull List<String> models) {

    public record PhaseDTO(@NonNull String title, @Nullable String detail) {}
}
