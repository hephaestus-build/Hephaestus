package de.tum.cit.aet.hephaestus.practices.contract;

import java.util.Map;
import org.jspecify.annotations.Nullable;

/** The files fixed for a practice version, or the default that the current release provides. */
public record WorkflowContentDTO(
        String name,
        String digest,
        Map<String, String> files,
        @Nullable WorkflowMetaDTO meta) {
    public WorkflowContentDTO {
        files = Map.copyOf(files);
    }
}
