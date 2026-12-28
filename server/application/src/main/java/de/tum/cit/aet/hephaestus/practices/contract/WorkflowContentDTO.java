package de.tum.cit.aet.hephaestus.practices.contract;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/** The files fixed for a practice version, or the default that the current release provides. */
@JsonInclude(JsonInclude.Include.ALWAYS)
public record WorkflowContentDTO(
        String name,
        String digest,
        Map<String, String> files,
        @Nullable WorkflowMetaDTO meta,
        State state) {
    public static final String REWRITE = "This workflow is written for an earlier version of Hephaestus. "
            + "Rewrite workflow.ts, or remove it to use the default.";

    @Schema(name = "PracticeWorkflowState")
    public enum State {
        READY,
        NEEDS_REWRITE
    }

    public WorkflowContentDTO {
        files = Map.copyOf(files);
    }
}
