package de.tum.cit.aet.hephaestus.work.project;

import static de.tum.cit.aet.hephaestus.work.spi.TeamSubmissionRefusedException.Reason.INVALID_INPUT;
import static de.tum.cit.aet.hephaestus.work.spi.TeamSubmissionRefusedException.Reason.UNSUPPORTED_KIND;

import de.tum.cit.aet.hephaestus.accounts.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.access.RateLimited;
import de.tum.cit.aet.hephaestus.accounts.auth.web.AccountPrincipal;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonAct;
import de.tum.cit.aet.hephaestus.work.project.dto.HostCaptureDraftDTO;
import de.tum.cit.aet.hephaestus.work.project.dto.HostCapturePreviewDTO;
import de.tum.cit.aet.hephaestus.work.project.dto.HostCaptureRequestDTO;
import de.tum.cit.aet.hephaestus.work.project.dto.HostCapturedVersionDTO;
import de.tum.cit.aet.hephaestus.work.spi.MemberCaptures;
import de.tum.cit.aet.hephaestus.work.spi.TeamSubmissionRefusedException;
import de.tum.cit.aet.hephaestus.work.spi.TeamSubmissions.Draft;
import de.tum.cit.aet.hephaestus.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceScopedController;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;

/**
 * An editor host previews and submits a board for a member's private review, in a workspace and without a team project:
 * {@code /workspaces/{workspaceSlug}/host/...}. The host chain has checked the session, the membership and the current
 * slug before a handler runs; the port checks the membership again while it holds the member.
 */
@WorkspaceScopedController
@TeamOnly
@RequestMapping("/host")
@Tag(name = "Host")
@SecurityRequirement(name = "hostSession")
@RequiredArgsConstructor
public class HostCaptureController {
    private static final String NOT_FOUND = "No such workspace for this session (unknown-workspace)";
    private static final String UNPROCESSABLE = "The session's editor does not capture this kind of work, or no indexer"
            + " reads it (unsupported-kind), or the document was refused (document-refused)";
    private static final String BAD_REQUEST =
            "The editor sent an invalid submission (invalid-input) or a Hephaestus session (session-refused)";
    private static final String TOO_MANY =
            "This account sent too many previews and submissions. Retry-After says when to send again.";

    private static final String NOT_TAKEN =
            "the workspace lets no AI read shared work (shared-work-ai-off), the workspace"
                    + " takes no private reviews (private-reviews-off), the account has not chosen yet which AI may work"
                    + " with it (no-ai-choice), its own AI choice allows no review here (own-ai-choice), or the"
                    + " account's stored boards reached the limit, and deleting one makes room"
                    + " (capture-storage-full)";

    private final MemberCaptures captures;

    @RateLimited(RateLimit.HOST_SUBMISSION)
    @PostMapping("/previews")
    @Operation(
            operationId = "previewHostCapture",
            summary = "Preview a board captured for a private review",
            description = "Reads the draft as a submission would and stores nothing.")
    @ApiResponse(
            responseCode = "200",
            description = "What a submission of the draft would store",
            useReturnTypeSchema = true)
    @ApiResponse(
            responseCode = "400",
            description = BAD_REQUEST,
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "401",
            description = "The session is not valid (grant-invalid)",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "404",
            description = NOT_FOUND,
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "409",
            description = "Nothing would be stored: " + NOT_TAKEN,
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "422",
            description = UNPROCESSABLE,
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "429",
            description = TOO_MANY,
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    public HostCapturePreviewDTO preview(
            WorkspaceContext workspace,
            @AuthenticationPrincipal AccountPrincipal session,
            @Valid @RequestBody HostCaptureDraftDTO request) {
        return HostCapturePreviewDTO.from(
                captures.preview(PersonAct.fromPrincipal(), workspace.id(), draft(session, request), request.extent()));
    }

    @RateLimited(RateLimit.HOST_SUBMISSION)
    @PostMapping("/submissions")
    @Operation(
            operationId = "submitHostCapture",
            summary = "Submit a board captured for a private review",
            description = "Stores the draft as a version that only this member reads. It asks for no review. The same"
                    + " requestKey with the same draft answers the version it stored, with created false, and so does"
                    + " the document that the newest version already holds, with the same extent. The same"
                    + " requestKey with another draft or extent is refused (request-key-reused).")
    @ApiResponse(
            responseCode = "200",
            description = "The existing version that holds this submission",
            useReturnTypeSchema = true)
    @ApiResponse(responseCode = "201", description = "The new version", useReturnTypeSchema = true)
    @ApiResponse(
            responseCode = "400",
            description = BAD_REQUEST,
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "401",
            description = "The session is not valid (grant-invalid)",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "404",
            description = NOT_FOUND,
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "409",
            description =
                    "Nothing was stored: the requestKey stored other work (request-key-reused), another change is in"
                            + " progress (submission-busy), or " + NOT_TAKEN,
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "422",
            description = UNPROCESSABLE,
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "429",
            description = TOO_MANY,
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    public ResponseEntity<HostCapturedVersionDTO> submit(
            WorkspaceContext workspace,
            @AuthenticationPrincipal AccountPrincipal session,
            @Valid @RequestBody HostCaptureRequestDTO request) {
        var version = captures.submit(
                PersonAct.fromPrincipal(),
                workspace.id(),
                draft(session, request.draft()),
                request.extent(),
                request.requestKey());
        return ResponseEntity.status(version.created() ? HttpStatus.CREATED : HttpStatus.OK)
                .body(HostCapturedVersionDTO.from(version));
    }

    @ExceptionHandler({HttpMessageNotReadableException.class, MethodArgumentNotValidException.class})
    ProblemDetail invalidRequest() {
        return new TeamSubmissionRefusedException(INVALID_INPUT).getBody();
    }

    /** What the session's editor captures follows from its client kind, never from the body. */
    private static Draft draft(AccountPrincipal session, HostCaptureDraftDTO request) {
        var kind =
                HostSubmissionController.capture(Objects.requireNonNull(session.clientKind())).privateKinds().stream()
                        .filter(captured -> captured.value().equals(request.kind()))
                        .findFirst()
                        .orElseThrow(() -> new TeamSubmissionRefusedException(UNSUPPORTED_KIND));
        return new Draft(
                null,
                kind,
                request.normalizer(),
                HostSubmissionController.decodeDocument(request.document()),
                request.title(),
                null,
                null,
                request.sourceKey());
    }
}
