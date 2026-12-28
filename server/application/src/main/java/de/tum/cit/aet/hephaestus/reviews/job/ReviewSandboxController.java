package de.tum.cit.aet.hephaestus.reviews.job;

import de.tum.cit.aet.hephaestus.agentruns.gateway.SandboxRun;
import de.tum.cit.aet.hephaestus.agentruns.gateway.route.SandboxRoute;
import de.tum.cit.aet.hephaestus.agentruns.proxy.ProxyAttempt;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunAuthority;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunKind;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.agentruns.run.ReadsContext;
import de.tum.cit.aet.hephaestus.agentruns.runtime.SandboxOutputArchive;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.spi.SandboxResult;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnAgentRuntime;
import de.tum.cit.aet.hephaestus.platform.runtime.RuntimeRole;
import de.tum.cit.aet.hephaestus.workspaces.authority.AuthorityBoundary;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.parameters.RequestBody;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Duration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/**
 * A review sandbox's workspace and result, on the routes that the image's review programs call: the routes of a review
 * Job's gateway session, here for the run that the sandbox holds. Each answers only while the claim holds the run.
 */
@SandboxRoute
@RestController
@RequestMapping("/internal/agent/runs/{runId}/runtime")
@PreAuthorize("isAuthenticated()")
@ConditionalOnAgentRuntime
@ConditionalOnBooleanProperty(RuntimeRole.AGENT_ENABLED_PROPERTY)
@Profile("!specs & !cds-training")
public class ReviewSandboxController {

    /** How the runner ended, as the run program reports it with the result (gateway-run.ts). */
    static final String EXIT_CODE_HEADER = "x-sandbox-exit-code";

    static final String TIMED_OUT_HEADER = "x-sandbox-timed-out";

    private final ReviewSandboxRuns reviews;
    private final AgentRuns runs;
    private final AgentRunAuthority authority;

    public ReviewSandboxController(ReviewSandboxRuns reviews, AgentRuns runs, AgentRunAuthority authority) {
        this.reviews = reviews;
        this.runs = runs;
        this.authority = authority;
    }

    /**
     * @param workspaceByteBudget the maximum size of the download and of the decoded tar
     * @param resultByteBudget the most that the result may hold, as {@link SandboxOutputArchive} reads it
     */
    public record Capabilities(int protocolVersion, long workspaceByteBudget, long resultByteBudget) {}

    @GetMapping
    @ReadsContext
    public Capabilities capabilities(SandboxRun run) {
        current(run);
        return new Capabilities(4, reviews.session(run).byteBudget(), SandboxOutputArchive.MAX_OUTPUT_BYTES);
    }

    @GetMapping("/workspace")
    @ApiResponse(
            responseCode = "200",
            description = "The workspace of the review",
            content = @Content(mediaType = "application/gzip", schema = @Schema(type = "string", format = "binary")))
    @ReadsContext
    public void workspace(SandboxRun run, HttpServletResponse response) throws IOException {
        current(run);
        var session = reviews.session(run);
        // Preparing the archive can wait: it is served only while the run's authority still holds.
        authority.require(run.fence(), AuthorityBoundary.CONTEXT_READ);
        try (var input = session.download()) {
            response.setContentType("application/gzip");
            response.setContentLengthLong(session.inputBytes());
            input.transferTo(response.getOutputStream());
        }
    }

    /** Its declared length is bounded on the gateway chain before this is reached. */
    @PostMapping(value = "/result", consumes = "application/x-tar")
    @RequestBody(
            required = true,
            content = @Content(mediaType = "application/x-tar", schema = @Schema(type = "string", format = "binary")))
    @ApiResponse(
            responseCode = "204",
            description = "The result is recorded",
            headers =
                    @Header(name = "ETag", description = "The digest of the result", schema = @Schema(type = "string")),
            content = @Content)
    @ReadsContext
    public void result(
            SandboxRun run,
            @RequestHeader("Content-Digest") String contentDigest,
            @RequestHeader(EXIT_CODE_HEADER) int exitCode,
            @RequestHeader(TIMED_OUT_HEADER) boolean timedOut,
            HttpServletRequest request,
            HttpServletResponse response) {
        current(run);
        try {
            var upload = reviews.receive(run, request.getInputStream(), contentDigest);
            // The upload can take long, and recording it can rebuild the evidence and seal staged results.
            authority.require(run.fence(), AuthorityBoundary.CONTEXT_READ);
            reviews.measured(
                    run, new SandboxResult(exitCode, upload.files(), "", timedOut, Duration.ZERO), upload.receivedAt());
            // Only now: the runner reads a 409 with this ETag as confirmed, and an error answer keeps the headers.
            response.setHeader("ETag", upload.etag());
            response.setStatus(HttpStatus.NO_CONTENT.value());
        } catch (IOException exception) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid result archive", exception);
        }
    }

    private void current(SandboxRun run) {
        if (run.kind() != AgentRunKind.REVIEW) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        // The gateway's answer to a claim that no longer holds its run, as its other routes give it.
        if (!runs.isCurrent(run.fence().run(), run.fence().epoch()))
            throw new ResponseStatusException(HttpStatus.CONFLICT, ProxyAttempt.ATTEMPT_ENDED);
    }
}
