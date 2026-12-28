package de.tum.cit.aet.hephaestus.mentor.gateway;

import de.tum.cit.aet.hephaestus.agentruns.gateway.SandboxRun;
import de.tum.cit.aet.hephaestus.agentruns.gateway.route.SandboxRoute;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunKind;
import de.tum.cit.aet.hephaestus.agentruns.run.ReadsContext;
import de.tum.cit.aet.hephaestus.agentruns.run.StaleRunException;
import de.tum.cit.aet.hephaestus.mentor.composer.ComposerTranscript;
import de.tum.cit.aet.hephaestus.mentor.composer.CompositionClosing;
import de.tum.cit.aet.hephaestus.mentor.composer.CompositionSessions;
import de.tum.cit.aet.hephaestus.mentor.composer.ReviewComposeSandboxKind;
import de.tum.cit.aet.hephaestus.mentor.job.ReviewCompositionContinuation;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnAgentRuntime;
import de.tum.cit.aet.hephaestus.platform.runtime.RuntimeRole;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.reviews.composer.CompositionStop;
import de.tum.cit.aet.hephaestus.reviews.handler.AdmissionConflictException;
import de.tum.cit.aet.hephaestus.reviews.handler.ResultAdmissionService;
import de.tum.cit.aet.hephaestus.reviews.review.PracticeReviewProperties;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;

/**
 * The feedback composer's routes of a {@code review_compose} run (ADR 0079, ADR 0069): the next session, each tool
 * call, the stop of the review on the work, and the close. {@link CompositionSessions} renders and checks everything and
 * keeps what each call decided, and {@link CompositionClosing} closes what the composition left open, so the composer
 * loop in the sandbox holds no provider token and no state that a guardrail depends on. Every write is fenced on the
 * run's current lease in its own transaction; a stale claim answers
 * {@code 409}, and inputs that are no longer retained answer {@code 410} with the stop as the reason.
 *
 * <p>Each session and each tool answer goes into the claim's {@link ComposerTranscript}, so that the gateway forwards
 * only model requests made of them. A tool call runs only when the claim's model wrote it, and only once. Any other
 * tool call answers {@code 403} and runs nothing.
 */
@SandboxRoute
@RestController
@RequestMapping("/internal/agent/runs/{runId}/composition")
@PreAuthorize("isAuthenticated()")
@ConditionalOnAgentRuntime
@ConditionalOnBooleanProperty(RuntimeRole.AGENT_ENABLED_PROPERTY)
@Profile("!specs & !cds-training")
@ApiResponse(
        responseCode = "410",
        description = "The inputs of the composition are gone: INPUTS_ERASED or INPUTS_GONE",
        content = @Content(mediaType = "application/problem+json", schema = @Schema(ref = "Problem")))
public class CompositionController {
    private final ReviewComposeSandboxKind kind;
    private final CompositionSessions sessions;
    private final CompositionClosing closing;
    private final ComposerTranscript transcript;

    public CompositionController(
            ReviewComposeSandboxKind kind,
            CompositionSessions sessions,
            CompositionClosing closing,
            ComposerTranscript transcript) {
        this.kind = kind;
        this.sessions = sessions;
        this.closing = closing;
        this.transcript = transcript;
    }

    @PostMapping("/next")
    @ApiResponse(
            responseCode = "200",
            description = "The next session, or the cause that stops every destination",
            useReturnTypeSchema = true)
    @ApiResponse(responseCode = "204", description = "No session is left", content = @Content)
    @ReadsContext
    public ResponseEntity<NextAnswer> next(SandboxRun run, @Valid @RequestBody NextRequest request) {
        return fenced(run, prepared -> {
            if (prepared.decision().withheld())
                return ResponseEntity.noContent().build();
            var composing = prepared.composing();
            var finished = EnumSet.noneOf(FeedbackDestination.class);
            finished.addAll(request.finished());
            var deadline = notAfter(composing);
            boolean last = closing.lastAttempt(composing.identity());
            var keys = request.finishedSessions();
            var nextSession = keys == null
                    ? sessions.next(composing.job(), composing.identity(), finished)
                    : sessions.next(composing.job(), composing.identity(), finished, keys);
            return nextSession
                    .map(next -> switch (next) {
                        case CompositionSessions.Session session -> {
                            if (session.scope() != null && keys == null)
                                throw new ResponseStatusException(HttpStatus.CONFLICT, "SESSION_KEY_REQUIRED");
                            var sessionId = transcript.issued(run.fence(), session);
                            yield ResponseEntity.ok(new NextAnswer(session, null, deadline, last, sessionId));
                        }
                        case CompositionSessions.Unavailable unavailable ->
                            ResponseEntity.ok(new NextAnswer(null, unavailable.cause(), deadline, last, null));
                    })
                    .orElseGet(() -> ResponseEntity.noContent().build());
        });
    }

    @PostMapping("/tools/{name}")
    @ApiResponse(responseCode = "200", description = "What the tool answered", useReturnTypeSchema = true)
    @ApiResponse(
            responseCode = "403",
            description = "The model did not write this tool call: NOT_A_MODEL_TOOL_CALL",
            content = @Content(mediaType = "application/problem+json", schema = @Schema(ref = "Problem")))
    @ReadsContext
    public CompositionSessions.ToolResult tool(
            SandboxRun run, @PathVariable String name, @Valid @RequestBody ToolRequest request) {
        return fenced(run, prepared -> {
            var composing = prepared.composing();
            String key = request.destination().name();
            var scope = request.scope();
            var id = request.sessionId();
            if (scope != null || id != null) {
                if (scope == null || id == null || !transcript.issuedTo(run.fence(), id, key, scope))
                    throw new ResponseStatusException(HttpStatus.FORBIDDEN, "NOT_A_MODEL_TOOL_CALL");
                key = id;
            }
            if (prepared.decision().withheld()
                    || !transcript.useCall(run.fence(), key, request.callId(), name, request.arguments()))
                throw new ResponseStatusException(HttpStatus.FORBIDDEN, "NOT_A_MODEL_TOOL_CALL");
            // The server never waits for a readback past the run's own end.
            Instant bound = notAfter(composing);
            Instant deadline = request.deadline().isBefore(bound) ? request.deadline() : bound;
            var result = sessions.tool(
                    composing.job(),
                    composing.identity(),
                    new CompositionSessions.ToolCall(
                            request.destination(),
                            request.callId(),
                            name,
                            request.arguments(),
                            request.publicationContext(),
                            deadline,
                            scope));
            transcript.answered(run.fence(), key, request.callId(), result.text());
            return result;
        });
    }

    @PostMapping("/stop")
    @ReadsContext
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void stop(SandboxRun run, @Valid @RequestBody StopRequest request) {
        fenced(run, prepared -> {
            if (!prepared.decision().withheld())
                sessions.stop(prepared.composing().job(), request.reason());
            return true;
        });
    }

    @PostMapping("/close")
    @ApiResponse(
            responseCode = "200",
            description = "The composition is closed or handed on",
            useReturnTypeSchema = true)
    @ReadsContext
    public CloseAnswer close(SandboxRun run, @Valid @RequestBody CloseRequest request) {
        return fenced(run, prepared -> {
            if (prepared.decision().withheld())
                return new CloseAnswer(prepared.decision().handedOn());
            var composing = prepared.composing();
            var scoped = request.sessionStops();
            return new CloseAnswer(
                    scoped == null
                            ? closing.close(composing.job(), composing.identity(), request.stops())
                            : closing.close(composing.job(), composing.identity(), request.stops(), scoped));
        });
    }

    private <T> T fenced(SandboxRun run, Function<ReviewComposeSandboxKind.Prepared, T> operation) {
        if (run.kind() != AgentRunKind.REVIEW_COMPOSE) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        try {
            return operation.apply(kind.prepare(run));
        } catch (ResultAdmissionService.StaleAttemptException | AdmissionConflictException stale) {
            throw new StaleRunException(run.fence(), stale);
        } catch (ReviewCompositionContinuation.InputsUnavailableException unavailable) {
            throw new ResponseStatusException(
                    HttpStatus.GONE, unavailable.erased() ? "INPUTS_ERASED" : "INPUTS_GONE", unavailable);
        }
    }

    /** The deadline that this composition run's first claim set. */
    private static Instant notAfter(ResultAdmissionService.Composing composing) {
        return PracticeReviewProperties.compositionWorkDeadline(
                Objects.requireNonNull(composing.deadline(), "A composition run has a deadline"));
    }

    /** @param finished the destinations whose sessions the composition already ended */
    public record NextRequest(
            List<FeedbackDestination> finished, @Nullable Set<String> finishedSessions) {
        public NextRequest(List<FeedbackDestination> finished) {
            this(finished, null);
        }

        public NextRequest {
            finished = List.copyOf(finished);
            if (finishedSessions != null) finishedSessions = Set.copyOf(finishedSessions);
        }
    }

    /**
     * The next session of a composition, or the cause that stops every destination.
     *
     * @param deadline when the run stops; each destination and model call shares this stored deadline
     * @param lastAttempt whether this attempt is the review's last: a passing cause then withholds instead of handing on
     */
    public record NextAnswer(
            CompositionSessions.@Nullable Session session,
            @Nullable CompositionStop unavailable,
            Instant deadline,
            boolean lastAttempt,
            @Nullable String sessionId) {}

    /**
     * One tool call of a composer session, as the model wrote it. The route checks it against the run's recorded model
     * calls, and it carries nothing else the server must trust: what earlier calls decided is read from the
     * composition's tool trace and its prepared rows.
     *
     * @param publicationContext the session's public history, as the session gave it
     * @param deadline the composition's deadline
     */
    public record ToolRequest(
            FeedbackDestination destination,
            @NotBlank @Size(max = 256) String callId,
            JsonNode arguments,
            @Nullable String publicationContext,
            Instant deadline,
            @Nullable @Size(max = 64) String scope,
            @Nullable @Size(max = 64) String sessionId) {}

    /**
     * Why the review on the work stopped.
     *
     * @param reason a cause the composer loop observes, or {@code COMPLETE} when its accepted publication needs no edit
     */
    public record StopRequest(String reason) {
        public StopRequest {
            if (!"COMPLETE".equals(reason) && !CompositionStop.loopReported(reason))
                throw new IllegalArgumentException("Not a stop the composer loop reports");
        }
    }

    /** @param stops the cause each destination stopped with, as the loop observed it; the server records the reason */
    public record CloseRequest(
            Map<FeedbackDestination, CompositionStop> stops,
            @Nullable Map<String, CompositionStop> sessionStops) {
        public CloseRequest(Map<FeedbackDestination, CompositionStop> stops) {
            this(stops, null);
        }

        public CloseRequest {
            if (sessionStops != null) {
                sessionStops = Map.copyOf(sessionStops);
                if (sessionStops.values().stream().anyMatch(stop -> !CompositionStop.loopReported(stop.name())))
                    throw new IllegalArgumentException("Not a stop the composer loop reports");
            }
            stops = Map.copyOf(stops);
            if (stops.values().stream().anyMatch(stop -> !CompositionStop.loopReported(stop.name())))
                throw new IllegalArgumentException("Not a stop the composer loop reports");
        }
    }

    /** @param handedOn the passing cause that left a destination open, so that another attempt composes it */
    public record CloseAnswer(@Nullable CompositionStop handedOn) {}
}
