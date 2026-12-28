package de.tum.cit.aet.hephaestus.practices.version.dto;

import de.tum.cit.aet.hephaestus.practices.contract.WorkflowContentDTO;
import de.tum.cit.aet.hephaestus.practices.version.PracticeWorkflowKind;
import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

@Schema(description = "What checks the work for one practice version")
public record VersionWorkflowDTO(
        @NonNull PracticeWorkflowKind kind,

        @Schema(description = "The item kind that it checks") @NonNull
        String itemKind,

        @Schema(description = "Why people review; present for MANUAL") @Nullable
        String reason,

        @Schema(description = "The workflow package that the version names; absent when it names none") @Nullable
        WorkflowPackageDTO workflowPackage,

        @Nullable WorkflowContentDTO content) {
    public VersionWorkflowDTO(
            PracticeWorkflowKind kind,
            String itemKind,
            @Nullable String reason,
            @Nullable WorkflowPackageDTO workflowPackage) {
        this(kind, itemKind, reason, workflowPackage, workflowPackage == null ? null : workflowPackage.content());
    }
}
