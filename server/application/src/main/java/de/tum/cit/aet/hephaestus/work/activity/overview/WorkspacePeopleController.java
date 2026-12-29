package de.tum.cit.aet.hephaestus.work.activity.overview;

import de.tum.cit.aet.hephaestus.platform.web.OffsetPageDTO;
import de.tum.cit.aet.hephaestus.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceScopedController;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;

@WorkspaceScopedController
@TeamOnly
@RequestMapping("/people")
@Tag(name = "Workspace People")
@RequiredArgsConstructor
class WorkspacePeopleController {
    private final WorkspacePeopleService people;

    @GetMapping
    @Operation(operationId = "listWorkspacePeople", summary = "List people in the workspace")
    OffsetPageDTO<WorkspacePersonDTO> list(
            WorkspaceContext context,
            @RequestParam(required = false) @Size(max = 200) @Nullable String q,
            @Parameter(schema = @Schema(type = "string")) @RequestParam(required = false) @Positive @Nullable Long team,
            @RequestParam(defaultValue = "false") boolean withoutTeam,
            @ParameterObject @PageableDefault(size = 30) Pageable pageable) {
        return OffsetPageDTO.from(people.list(context.id(), q, team, withoutTeam, pageable));
    }

    @GetMapping("/open-work")
    @PreAuthorize("@workspaceSecure.isMemberWithoutElevation()")
    @Operation(
            operationId = "listMemberWork",
            summary = "Read the open work of team members in repositories that the reader can access")
    List<MemberWorkDTO> openWork(WorkspaceContext context) {
        return people.openWork(context.id());
    }

    @GetMapping("/{personId}")
    @Operation(operationId = "getWorkspacePerson", summary = "Read a person in the workspace")
    WorkspacePersonDTO person(WorkspaceContext context, @PathVariable String personId) {
        return people.person(context.id(), personId);
    }
}
