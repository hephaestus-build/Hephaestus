package de.tum.cit.aet.hephaestus.practices.catalog.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.practices.catalog.CatalogChangeKind;
import de.tum.cit.aet.hephaestus.practices.catalog.CatalogEntryState;
import de.tum.cit.aet.hephaestus.practices.version.PracticeDefinition;
import de.tum.cit.aet.hephaestus.practices.version.dto.WorkflowPackageDTO;
import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.Nullable;

@JsonInclude(JsonInclude.Include.ALWAYS)
public record CatalogPracticeDTO(
        String slug,
        String kind,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) @Nullable
        String groupSlug,

        PracticeDefinition definition,
        @Nullable WorkflowPackageDTO workflowPackage,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) @Nullable
        PracticeDefinition shipped,

        @Nullable WorkflowPackageDTO shippedWorkflowPackage,

        int position,
        boolean excluded,
        CatalogEntryState state,
        CatalogChangeKind changeKind,
        boolean offered,

        @Schema(
                description =
                        "Why no workspace can adopt this practice, also when it and its group are included. Null when nothing prevents it")
        @Nullable
        String blockedReason,

        String etag) {}
