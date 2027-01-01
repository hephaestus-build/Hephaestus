package de.tum.cit.aet.hephaestus.context.evidence.host;

import static de.tum.cit.aet.hephaestus.context.entities.items.spi.BoardCaptures.MAX_DOCUMENT_BYTES;
import static de.tum.cit.aet.hephaestus.context.entities.items.spi.CaptureRefusedException.Reason.INVALID_INPUT;
import static de.tum.cit.aet.hephaestus.context.entities.items.spi.CaptureRefusedException.Reason.UNSUPPORTED_KIND;

import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimited;
import de.tum.cit.aet.hephaestus.accounts.sessions.clientsession.InstalledClientKind;
import de.tum.cit.aet.hephaestus.accounts.sessions.web.AccountPrincipal;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.BoardCaptures;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.BoardCaptures.Draft;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.CaptureRefusedException;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SnapshotRefusal;
import de.tum.cit.aet.hephaestus.context.evidence.host.dto.HostCaptureDraftDTO;
import de.tum.cit.aet.hephaestus.context.evidence.host.dto.HostCapturePreviewDTO;
import de.tum.cit.aet.hephaestus.context.evidence.host.dto.HostCaptureRequestDTO;
import de.tum.cit.aet.hephaestus.context.evidence.host.dto.HostCapturedVersionDTO;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceScopedController;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonAct;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.Base64;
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
 * An editor host previews a board and sends it for a review: {@code /workspaces/{workspaceSlug}/host/...}.
 * The host chain has checked the session, the membership and the current slug before a handler runs; the port checks the
 * membership again while it holds the member.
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
            "the workspace takes no board reviews (board-reviews-off), the account has not chosen yet which AI may work"
                    + " with it (no-ai-choice), or its own AI choice allows no review here (own-ai-choice)";

    private static final int MAX_BASE64_LENGTH = 4 * ((MAX_DOCUMENT_BYTES + 2) / 3);

    /** The largest document as base64, with room for the title and the other fields. */
    static final long MAX_BODY_BYTES = MAX_BASE64_LENGTH + 128 * 1024;

    private final BoardCaptures captures;

    @RateLimited(RateLimit.HOST_SUBMISSION)
    @PostMapping("/previews")
    @Operation(
            operationId = "previewHostCapture",
            summary = "Preview a board captured for a review",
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
            summary = "Submit a board captured for a review",
            description = "Stores the draft as a version of the board with this key. It asks for no review. The same"
                    + " requestKey with the same draft answers the version it stored, with created false, and so does"
                    + " the document that this member's newest version already holds, with the same extent. The same"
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
        return new CaptureRefusedException(INVALID_INPUT).getBody();
    }

    /** What the session's editor captures follows from its client kind, never from the body. */
    private static Draft draft(AccountPrincipal session, HostCaptureDraftDTO request) {
        if (session.clientKind() != InstalledClientKind.FIGMA_PLUGIN || !ItemKind.CAPTURED_BOARD.equals(request.kind()))
            throw new CaptureRefusedException(UNSUPPORTED_KIND);
        return new Draft(
                new ItemKind(ItemKind.CAPTURED_BOARD),
                request.normalizer(),
                decodeDocument(request.document()),
                request.title(),
                request.sourceKey());
    }

    private static byte[] decodeDocument(String encoded) {
        // Refused before decoding, so an oversize document is never decoded.
        if (encoded.length() > MAX_BASE64_LENGTH) throw new CaptureRefusedException(SnapshotRefusal.TOO_LARGE);
        byte[] decoded;
        try {
            decoded = Base64.getDecoder().decode(encoded);
        } catch (IllegalArgumentException notBase64) {
            throw new CaptureRefusedException(INVALID_INPUT, notBase64);
        }
        if (decoded.length > MAX_DOCUMENT_BYTES) throw new CaptureRefusedException(SnapshotRefusal.TOO_LARGE);
        return decoded;
    }
}
