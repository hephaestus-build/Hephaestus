package de.tum.cit.aet.hephaestus.learning.material;

import de.tum.cit.aet.hephaestus.learning.material.contract.LearningKind;
import de.tum.cit.aet.hephaestus.learning.material.dto.LearningEntryDTO;
import de.tum.cit.aet.hephaestus.learning.material.dto.LearningMaterialDTO;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceScopedController;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import io.swagger.v3.oas.annotations.Operation;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;

/** What every member reads of Learning. */
@WorkspaceScopedController
@TeamOnly
@RequestMapping("/learning")
@RequiredArgsConstructor
@ConditionalOnServerRole
public class LearningController {
    private final LearningReads reads;

    @GetMapping("/material")
    @PreAuthorize("@workspaceSecure.isMember()")
    @Operation(operationId = "listMaterial", summary = "List the material in use, by its name")
    public List<LearningMaterialDTO> material(
            WorkspaceContext ctx, @RequestParam(required = false) @Nullable LearningKind kind) {
        return reads.material(ctx, kind);
    }

    @GetMapping("/entries/{key}")
    @PreAuthorize("@workspaceSecure.isMember()")
    @Operation(
            operationId = "getLearningEntry",
            summary = "Read a competency or a material",
            description = "An archived entry opens too. An entry that was never published is not found.")
    public LearningEntryDTO entry(WorkspaceContext ctx, @PathVariable String key) {
        return reads.entry(ctx, key);
    }
}
