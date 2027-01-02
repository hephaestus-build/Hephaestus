package de.tum.cit.aet.hephaestus.reviews.history;

import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimited;
import de.tum.cit.aet.hephaestus.accounts.account.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.history.dto.WorkAcrossWorkspacesDTO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Outside any one workspace: the workspaces come from the caller's own memberships ({@link
 * WorkAcrossWorkspacesService}), and each is read through its own authorization check. The class is listed in
 * {@code MultiTenancyArchitectureTest.OUTSIDE_ANY_WORKSPACE}, and {@code WorkAcrossWorkspacesIntegrationTest} proves
 * the bound.
 */
@RestController
@ConditionalOnServerRole
@RequestMapping("/user/work")
@Tag(name = "Practice review requests")
@RequiredArgsConstructor
@Validated
@PreAuthorize("isAuthenticated()")
public class WorkAcrossWorkspacesController {

    private final WorkAcrossWorkspacesService work;

    @RateLimited(RateLimit.WORK_READ)
    @GetMapping
    @Operation(
            summary = "Find a piece of work in every workspace of the caller",
            description = "Reads the address only: nothing is fetched from it. The answer lists, by workspace name,"
                    + " each active workspace of the caller that monitors the work, with the review context and"
                    + " the trace of the caller's latest own review, as that workspace's own routes return them."
                    + " A workspace that could not be asked is listed as unavailable. A suspended workspace, a"
                    + " workspace that the caller has left, a personal space and a workspace without a GitHub or"
                    + " GitLab connection are never listed. Feedback and results come from the workspace's own"
                    + " routes.",
            operationId = "resolveWorkAcrossWorkspaces")
    @ApiResponse(
            responseCode = "200",
            description = "The workspaces of the caller that know the work",
            content = @Content(schema = @Schema(implementation = WorkAcrossWorkspacesDTO.class)))
    @ApiResponse(
            responseCode = "400",
            description = "Not an HTTPS address",
            content =
                    @Content(
                            mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                            schema = @Schema(implementation = ProblemDetail.class)))
    public WorkAcrossWorkspacesDTO resolveWorkAcrossWorkspaces(
            @Parameter(description = "The provider page's address, as the browser shows it")
                    @RequestParam
                    @Size(max = 2048)
                    String url) {
        return work.resolve(SecurityUtils.getCurrentAccountId().orElseThrow(), url);
    }
}
