package de.tum.cit.aet.hephaestus.context.integrations.figma.entities.items;

import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimited;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.evidence.submission.adapter.CapturedBoardDescriptor;
import de.tum.cit.aet.hephaestus.context.integrations.figma.entities.items.FigJamInsightsDTO.FigJamBoardRowDTO;
import de.tum.cit.aet.hephaestus.context.queries.AdmittedWorkService;
import de.tum.cit.aet.hephaestus.context.queries.WorkItemPageDTO;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceScopedController;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonAct;
import de.tum.cit.aet.hephaestus.platform.web.CursorPageDTO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;

@TeamOnly
@WorkspaceScopedController
@RequestMapping("/work/figma")
@RequiredArgsConstructor
public class FigJamBoardController {
    private final AdmittedWorkService work;
    private final FigJamBoards boards;

    @Schema(name = "FigJamBoardPage")
    public record FigJamBoardPageDTO(
            @NonNull WorkItemPageDTO work, @NonNull FigJamBoardDTO board) {}

    @GetMapping("/boards")
    @RateLimited(RateLimit.PROVIDER_CALL)
    @PreAuthorize("@workspaceSecure.isMemberWithoutElevation()")
    @Operation(
            operationId = "listFigJamBoards",
            summary = "List the FigJam boards that you submitted, last submission first")
    public CursorPageDTO<FigJamBoardRowDTO> listFigJamBoards(
            WorkspaceContext workspace,
            @ParameterObject FigJamBoards.Filter filter,
            @RequestParam(required = false) @Nullable String cursor,
            @RequestParam(defaultValue = "50") int size,
            @Parameter(hidden = true) @RequestParam MultiValueMap<String, String> parameters) {
        FigJamBoards.Filter.check(parameters, Set.of("cursor", "size"));
        return boards.list(PersonAct.fromPrincipal(), workspace.id(), filter, cursor, size);
    }

    @GetMapping("/insights")
    @PreAuthorize("@workspaceSecure.isMemberWithoutElevation()")
    @Operation(
            operationId = "getFigJamInsights",
            summary = "Count the FigJam boards that you submitted by day, with the same filter as the list")
    public FigJamInsightsDTO getFigJamInsights(
            WorkspaceContext workspace,
            @ParameterObject FigJamBoards.Filter filter,
            @Parameter(hidden = true) @RequestParam MultiValueMap<String, String> parameters) {
        FigJamBoards.Filter.check(parameters, Set.of());
        return boards.insights(PersonAct.fromPrincipal(), workspace.id(), filter);
    }

    @GetMapping("/boards/{itemId}")
    @RateLimited(RateLimit.PROVIDER_CALL)
    @PreAuthorize("@workspaceSecure.isMemberWithoutElevation()")
    @Operation(
            operationId = "getFigJamBoard",
            summary = "Read your newest submission of one FigJam board with its results")
    public ResponseEntity<FigJamBoardPageDTO> getFigJamBoard(WorkspaceContext workspace, @PathVariable String itemId) {
        var act = PersonAct.fromPrincipal();
        var opened = work.open(
                workspace.id(),
                act,
                itemId,
                IntegrationKind.FIGMA,
                CapturedBoardDescriptor.BOARD,
                root -> boards.board(act, root));
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(new FigJamBoardPageDTO(opened.work(), opened.content()));
    }
}
