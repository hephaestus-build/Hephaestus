package de.tum.cit.aet.hephaestus.aimodels.proxy;

import de.tum.cit.aet.hephaestus.agentruns.catalog.LlmApiProtocol;
import de.tum.cit.aet.hephaestus.agentruns.gateway.route.SandboxRoute;
import de.tum.cit.aet.hephaestus.agentruns.proxy.ProxyAttempt;
import de.tum.cit.aet.hephaestus.agentruns.run.call.CallTranscript;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnAgentRuntime;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * The model routes of the sandbox gateway. A {@code review_compose} run's request goes on only when it continues the
 * claim's conversation as the {@link CallTranscript} allows it, and the reply and tool calls of its answer go into
 * that transcript before the answer leaves. The composer streams: the server assembles the stream's answer
 * ({@link ComposerStreamAnswer}), records it, and only then writes it as the stream's last event, which the composer
 * reads as the answer.
 */
@SandboxRoute
@RestController
@RequestMapping("/internal/llm")
@ConditionalOnAgentRuntime
public class LlmProxyController {
    private static final Logger log = LoggerFactory.getLogger(LlmProxyController.class);
    private static final String PREFIX = "/internal/llm";

    private final LlmProxyService proxyService;
    private final CallTranscript transcript;
    private final ProxyAccounting accounting;
    private final ObjectMapper mapper;

    LlmProxyController(
            LlmProxyService proxyService, CallTranscript transcript, ProxyAccounting accounting, ObjectMapper mapper) {
        this.proxyService = proxyService;
        this.transcript = transcript;
        this.accounting = accounting;
        this.mapper = mapper;
    }

    private static final String RETRY_AFTER =
            "When the answer names a wait: the seconds, or an HTTP date of the provider";

    @PostMapping({"/chat/completions", "/responses", "/v1/messages"})
    @Parameter(
            name = ProxyRouting.DRAFT_MODEL_HEADER,
            in = ParameterIn.HEADER,
            description = "The model that a report draft must use; required for a report draft",
            schema = @Schema(type = "string"))
    @Parameter(
            name = ProxyCallLedger.PRACTICE_HEADER,
            in = ParameterIn.HEADER,
            description =
                    "The practice id, or up to 200 distinct practice ids in ascending order separated by commas for a step",
            schema = @Schema(type = "string"))
    @Parameter(
            name = ProxyCallLedger.STEP_HEADER,
            in = ParameterIn.HEADER,
            description = "The open agent step of a workflow session. Required for a practice in a workflow.",
            schema = @Schema(type = "string", format = "uuid"))
    @io.swagger.v3.oas.annotations.parameters.RequestBody(
            required = true,
            description = "A streamed request in the protocol of the model's provider",
            content = @Content(mediaType = "application/json", schema = @Schema(type = "object")))
    @ApiResponse(
            responseCode = "200",
            description =
                    "The answer in the protocol of the model's provider. In a composition, the gateway adds the event "
                            + ComposerStreamAnswer.EVENT
                            + " after the provider's last one, when the stream is complete and its answer is recorded. Its"
                            + " data is the whole answer as JSON. The composer reads only this event of the stream, and one without"
                            + " it is a failed call. An answer that is not a stream has no such event",
            content = {
                @Content(mediaType = "text/event-stream", schema = @Schema(type = "string")),
                @Content(mediaType = "application/json", schema = @Schema(type = "object"))
            })
    @ApiResponse(
            responseCode = "400",
            description =
                    "The body is missing or no JSON object, asks for no stream or for more output than the run may"
                            + " take, or the request has a query string other than beta=true on /v1/messages. The body is"
                            + " text",
            content = @Content)
    @ApiResponse(
            responseCode = "402",
            description = "The budget of the scan does not permit the call",
            content = @Content(mediaType = "application/problem+json", schema = @Schema(ref = "Problem")))
    @ApiResponse(responseCode = "403", description = "This sandbox may not make this call", content = @Content)
    @ApiResponse(
            responseCode = "404",
            description = "The model of the run uses another protocol",
            content = @Content(mediaType = "application/problem+json", schema = @Schema(ref = "Problem")))
    @ApiResponse(
            responseCode = "429",
            description =
                    "A budget is spent or held, a draft allowance is used up, or too many requests or calls are in"
                            + " flight. The body is text, JSON or a problem",
            headers =
                    @Header(
                            name = HttpHeaders.RETRY_AFTER,
                            description = RETRY_AFTER,
                            schema = @Schema(type = "string")),
            content = @Content)
    @ApiResponse(
            responseCode = "502",
            description = "The model is not configured, or its provider is not reachable. The body is text",
            content = @Content)
    @ApiResponse(
            responseCode = "503",
            description =
                    "The model has no capacity or is paused, or the server cannot answer now. The body is text, JSON or a"
                            + " problem, or is empty",
            headers =
                    @Header(
                            name = HttpHeaders.RETRY_AFTER,
                            description = RETRY_AFTER,
                            schema = @Schema(type = "string")),
            content = @Content)
    @ApiResponse(
            responseCode = "504",
            description = "The provider did not answer in time. The body is JSON with the member error",
            content = @Content)
    @ApiResponse(
            responseCode = "4XX",
            description = "Another status of the provider. It can also answer a status above, with its own body",
            headers =
                    @Header(
                            name = LlmProxyService.REFUSAL_HEADER,
                            description = "On any error status, when a rule of the gateway refused the call: that rule",
                            schema = @Schema(implementation = ProxyRefusal.class)),
            content = @Content)
    @ApiResponse(responseCode = "5XX", description = "Another status of the provider", content = @Content)
    public @Nullable ResponseEntity<?> proxy(
            HttpServletRequest request,
            HttpServletResponse response,
            @RequestHeader HttpHeaders incomingHeaders,
            @RequestBody(required = false) byte @Nullable [] body) {
        ProxyAttempt composing = composing();
        Optional<LlmApiProtocol> protocol = protocol(request);
        CallTranscript.Forward forward = null;
        if (composing != null && protocol.isPresent() && body != null) {
            switch (transcript.check(
                    composing.workspaceId(), composing.runId(), composing.epoch(), protocol.get(), body)) {
                case CallTranscript.Refuse refuse -> {
                    accounting.refused(ProxyRefusal.NOT_COMPOSER_REQUEST);
                    log.warn(
                            "Refused a model request that does not continue the composer's conversation: runId={}, reason={}",
                            composing.runId(),
                            refuse.reason());
                    return ResponseEntity.status(HttpStatus.FORBIDDEN)
                            .header(LlmProxyService.REFUSAL_HEADER, ProxyRefusal.NOT_COMPOSER_REQUEST.name())
                            .body("This request does not continue this composition's conversation: " + refuse.reason());
                }
                case CallTranscript.Replay replay -> {
                    var refused = proxyService.replayRefusal();
                    if (refused != null) return refused;
                    // The composer lost the answer on its way; the model is not asked again.
                    log.info("Served a composer conversation its recorded answer again: runId={}", composing.runId());
                    return ResponseEntity.ok()
                            .contentType(MediaType.APPLICATION_JSON)
                            .body(replay.answer());
                }
                case CallTranscript.Forward found -> forward = found;
            }
        }
        ComposerStreamAnswer streamed = forward != null ? new ComposerStreamAnswer(protocol.get(), mapper) : null;
        var answer = proxyService.proxy(request, response, incomingHeaders, body, streamed);
        if (composing == null || forward == null) return answer;
        if (answer == null) {
            // The stream wrote the response; its answer leaves as the last event, once the transcript holds it.
            JsonNode assembled = streamed != null && isSuccess(response.getStatus()) ? streamed.answer() : null;
            if (assembled != null && record(composing, protocol.get(), forward, mapper.writeValueAsBytes(assembled)))
                writeAnswer(response, mapper.writeValueAsString(assembled));
            return null;
        }
        // A provider that answers a streamed request with one body is served as before.
        if (answer.getStatusCode().is2xxSuccessful()
                && answer.getBody() instanceof byte[] served
                && !record(composing, protocol.get(), forward, served))
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).build();
        return answer;
    }

    /**
     * Records a served answer in the claim's transcript; {@code false} when it could not be. An answer that the
     * transcript does not hold could not be continued, so the composer asks again instead.
     */
    private boolean record(
            ProxyAttempt composing, LlmApiProtocol protocol, CallTranscript.Forward forward, byte[] answer) {
        try {
            transcript.served(composing.workspaceId(), composing.runId(), composing.epoch(), protocol, forward, answer);
            return true;
        } catch (RuntimeException unrecorded) {
            log.warn("Could not record a composer answer: runId={}", composing.runId(), unrecorded);
            return false;
        }
    }

    /** A stream without this event ended before its answer was recorded: the composer reads it as a provider failure. */
    private static void writeAnswer(HttpServletResponse response, String answer) {
        try {
            var out = response.getOutputStream();
            // The blank line first ends a last upstream event that the provider left open.
            out.write(("\n\nevent: " + ComposerStreamAnswer.EVENT + "\ndata: " + answer + "\n\n")
                    .getBytes(StandardCharsets.UTF_8));
            out.flush();
        } catch (IOException clientGone) {
            log.debug("The composer left before its answer event");
        }
    }

    private static boolean isSuccess(int status) {
        return status >= 200 && status < 300;
    }

    /** The review attempt of the caller when its run composes. */
    private @Nullable ProxyAttempt composing() {
        if (!(SecurityContextHolder.getContext().getAuthentication() instanceof JobTokenAuthentication token))
            return null;
        ProxyAttempt job = token.getPrincipal().job();
        return job != null && transcript.composes(job.workspaceId(), job.runId()) ? job : null;
    }

    private static Optional<LlmApiProtocol> protocol(HttpServletRequest request) {
        return Arrays.stream(LlmApiProtocol.values())
                .filter(protocol -> (PREFIX + protocol.upstreamPath()).equals(request.getRequestURI()))
                .findFirst();
    }
}
