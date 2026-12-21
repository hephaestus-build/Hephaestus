package de.tum.cit.aet.hephaestus.aimodels.proxy;

import de.tum.cit.aet.hephaestus.agentruns.gateway.SandboxRoute;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnAgentRuntime;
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

@SandboxRoute
@RestController
@RequestMapping("/internal/llm")
@ConditionalOnAgentRuntime
public class LlmProxyController {
    private final LlmProxyService proxyService;

    LlmProxyController(LlmProxyService proxyService) {
        this.proxyService = proxyService;
    }

    @PostMapping({"/chat/completions", "/responses", "/v1/messages"})
    public @Nullable ResponseEntity<?> proxy(
            HttpServletRequest request,
            HttpServletResponse response,
            @RequestHeader HttpHeaders incomingHeaders,
            @RequestBody(required = false) byte @Nullable [] body) {
        return proxyService.proxy(request, response, incomingHeaders, body, null);
    }
}
