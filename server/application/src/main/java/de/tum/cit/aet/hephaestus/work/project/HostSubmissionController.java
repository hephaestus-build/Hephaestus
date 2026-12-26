package de.tum.cit.aet.hephaestus.work.project;

import static de.tum.cit.aet.hephaestus.work.spi.TeamSubmissionRefusedException.Reason.INVALID_INPUT;
import static de.tum.cit.aet.hephaestus.work.spi.TeamSubmissionRefusedException.Reason.UNSUPPORTED_KIND;
import static de.tum.cit.aet.hephaestus.work.spi.TeamSubmissions.MAX_DOCUMENT_BYTES;

import de.tum.cit.aet.hephaestus.accounts.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.access.RateLimited;
import de.tum.cit.aet.hephaestus.accounts.auth.clientsession.InstalledClientKind;
import de.tum.cit.aet.hephaestus.work.project.dto.HostSubmissionDraftDTO;
import de.tum.cit.aet.hephaestus.work.project.dto.HostSubmissionPreviewDTO;
import de.tum.cit.aet.hephaestus.work.project.dto.HostSubmitRequestDTO;
import de.tum.cit.aet.hephaestus.work.project.dto.HostSubmittedVersionDTO;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.SnapshotRefusal;
import de.tum.cit.aet.hephaestus.work.spi.TeamSubmissionRefusedException;
import de.tum.cit.aet.hephaestus.work.spi.TeamSubmissions;
import de.tum.cit.aet.hephaestus.work.spi.TeamSubmissions.CaptureRoute;
import de.tum.cit.aet.hephaestus.work.spi.TeamSubmissions.Draft;
import de.tum.cit.aet.hephaestus.work.spi.TeamSubmissions.Note;
import de.tum.cit.aet.hephaestus.work.spi.TeamSubmissions.Sender;
import de.tum.cit.aet.hephaestus.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceScopedController;
import de.tum.cit.aet.hephaestus.workspaces.project.HostSessionPrincipal;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.net.URI;
import java.util.Base64;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;

/**
 * An editor host previews and submits work for one team project of its session:
 * {@code /workspaces/{workspaceSlug}/host/teams/{teamProjectId}/...}. The host chain has checked the session, the team
 * project and the current slug of its workspace before a handler runs (ADR 0175 rule 5); the port checks the membership
 * again while it holds the team. What a host may capture follows from its session's client kind, never from the body.
 */
@WorkspaceScopedController
@TeamOnly
@RequestMapping("/host/teams/{teamProjectId}")
@Tag(name = "Host")
@SecurityRequirement(name = "hostSession")
@RequiredArgsConstructor
public class HostSubmissionController {

    /** The largest document as base64. */
    static final int MAX_BASE64_LENGTH = 4 * ((MAX_DOCUMENT_BYTES + 2) / 3);

    private static final String NOT_FOUND = "No such team project for this session (unknown-team), or no such item"
            + " in the team project (unknown-item)";
    private static final String UNPROCESSABLE = "The session's editor does not capture this item kind, or no indexer"
            + " reads it (unsupported-kind), or the document was refused (document-refused)";
    private static final String BAD_REQUEST =
            "The editor sent an invalid submission (invalid-input) or a Hephaestus session (session-refused)";
    private static final String TOO_MANY =
            "This account sent too many previews and submissions. Retry-After says when to send again.";

    private final TeamSubmissions submissions;

    /**
     * What an editor of one client kind captures: the route its documents arrive by, the item kinds it sends for a team
     * and for a member's private review, and the hosts that its live links may name.
     */
    record Capture(CaptureRoute route, Set<ItemKind> kinds, Set<ItemKind> privateKinds, Set<String> linkHosts) {}

    @RateLimited(RateLimit.HOST_SUBMISSION)
    @PostMapping("/previews")
    @Operation(
            operationId = "previewHostSubmission",
            summary = "Preview work captured in an editor",
            description = "Reads the draft as a submission would and stores nothing.")
    @ApiResponse(responseCode = "200", description = "What a submission of the draft would store")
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
            responseCode = "422",
            description = UNPROCESSABLE,
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "429",
            description = TOO_MANY,
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    public HostSubmissionPreviewDTO preview(
            WorkspaceContext workspaceContext,
            @AuthenticationPrincipal HostSessionPrincipal session,
            @PathVariable UUID teamProjectId,
            @Valid @RequestBody HostSubmissionDraftDTO request) {
        return HostSubmissionPreviewDTO.from(
                submissions.preview(sender(workspaceContext, session), draft(capture(session.clientKind()), request)));
    }

    @RateLimited(RateLimit.HOST_SUBMISSION)
    @PostMapping("/submissions")
    @Operation(
            operationId = "submitHostVersion",
            summary = "Submit a version of work captured in an editor",
            description = "Stores the draft as a version of the team project's item. The same requestKey with the same"
                    + " draft answers the version it stored, with created false. The same requestKey with another"
                    + " draft is refused (request-key-reused).")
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
            description = "The requestKey stored other work (request-key-reused), the workspace keeps no new team work"
                    + " (retention-ended), or another change holds the team (submission-busy)",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "422",
            description = UNPROCESSABLE,
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "429",
            description = TOO_MANY,
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    public ResponseEntity<HostSubmittedVersionDTO> submit(
            WorkspaceContext workspaceContext,
            @AuthenticationPrincipal HostSessionPrincipal session,
            @PathVariable UUID teamProjectId,
            @Valid @RequestBody HostSubmitRequestDTO request) {
        var capture = capture(session.clientKind());
        var version = submissions.submit(
                sender(workspaceContext, session),
                capture.route(),
                draft(capture, request.draft()),
                request.requestKey());
        var status = version.created() ? HttpStatus.CREATED : HttpStatus.OK;
        return ResponseEntity.status(status).body(HostSubmittedVersionDTO.from(version));
    }

    @ExceptionHandler({HttpMessageNotReadableException.class, MethodArgumentNotValidException.class})
    ProblemDetail invalidRequest() {
        return new TeamSubmissionRefusedException(INVALID_INPUT).getBody();
    }

    /**
     * The session's account, for the one team project that the chain verified for this path. The workspace filter
     * resolved the workspace from the slug and answered unknown-team when it is not the session's.
     */
    static Sender sender(WorkspaceContext workspace, HostSessionPrincipal session) {
        var team = Objects.requireNonNull(session.team(), "the host chain resolves the team of this path");
        return new Sender(workspace.id(), team.teamId(), session.accountId());
    }

    /** What an editor of this kind captures. A kind that is no editor captures nothing (unsupported-kind). */
    static Capture capture(InstalledClientKind kind) {
        return switch (kind) {
            case FIGMA_PLUGIN ->
                new Capture(
                        CaptureRoute.PLUGIN_CAPTURE,
                        Set.of(new ItemKind("team.board"), new ItemKind("team.design")),
                        Set.of(new ItemKind(ItemKind.CAPTURED_BOARD)),
                        Set.of("figma.com", "www.figma.com"));
            case BROWSER_EXTENSION, MCP_CLIENT -> throw new TeamSubmissionRefusedException(UNSUPPORTED_KIND);
        };
    }

    private static Draft draft(Capture capture, HostSubmissionDraftDTO request) {
        var kind = capture.kinds().stream()
                .filter(captured -> captured.value().equals(request.kind()))
                .findFirst()
                .orElseThrow(() -> new TeamSubmissionRefusedException(UNSUPPORTED_KIND));
        var note = request.note();
        return new Draft(
                request.itemId(),
                kind,
                request.normalizer(),
                decodeDocument(request.document()),
                request.title(),
                note == null ? null : new Note(note.text(), note.sharedWithReview()),
                checkedLiveLink(capture, request.liveLink()),
                request.sourceKey(),
                request.extent());
    }

    /** The port checks the shape of any live link; the editor's own hosts are checked here. */
    private static @Nullable URI checkedLiveLink(Capture capture, @Nullable URI link) {
        if (link == null) return null;
        var host = link.getHost();
        if (host == null || !capture.linkHosts().contains(host.toLowerCase(Locale.ROOT)))
            throw new TeamSubmissionRefusedException(INVALID_INPUT);
        return link;
    }

    static byte[] decodeDocument(String encoded) {
        // Refused before decoding, so an oversize document is never decoded.
        if (encoded.length() > MAX_BASE64_LENGTH) throw new TeamSubmissionRefusedException(SnapshotRefusal.TOO_LARGE);
        byte[] decoded;
        try {
            decoded = Base64.getDecoder().decode(encoded);
        } catch (IllegalArgumentException notBase64) {
            throw new TeamSubmissionRefusedException(INVALID_INPUT, notBase64);
        }
        if (decoded.length > MAX_DOCUMENT_BYTES) throw new TeamSubmissionRefusedException(SnapshotRefusal.TOO_LARGE);
        return decoded;
    }
}
