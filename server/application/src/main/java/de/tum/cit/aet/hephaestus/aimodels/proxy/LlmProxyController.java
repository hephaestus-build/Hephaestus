package de.tum.cit.aet.hephaestus.aimodels.proxy;

import de.tum.cit.aet.hephaestus.agentruns.gateway.route.SandboxRoute;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnAgentRuntime;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** The model routes of the sandbox gateway. */
@SandboxRoute
@RestController
@RequestMapping("/internal/llm")
@ConditionalOnAgentRuntime
public class LlmProxyController {
    private final LlmProxyService proxyService;

    LlmProxyController(LlmProxyService proxyService) {
        this.proxyService = proxyService;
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
            name = ProxyCallLedger.STEP_HEADER,
            in = ParameterIn.HEADER,
            description = "The open agent call of a review workflow",
            schema = @Schema(type = "string", format = "uuid"))
    @io.swagger.v3.oas.annotations.parameters.RequestBody(
            required = true,
            description = "A streamed request in the protocol of the model's provider",
            content = @Content(mediaType = "application/json", schema = @Schema(type = "object")))
    @ApiResponse(
            responseCode = "200",
            description = "The answer in the protocol of the model's provider",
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
        return proxyService.proxy(request, response, incomingHeaders, body);
    }
}
