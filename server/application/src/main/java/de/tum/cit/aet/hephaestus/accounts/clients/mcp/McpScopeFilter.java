package de.tum.cit.aet.hephaestus.accounts.clients.mcp;

import de.tum.cit.aet.hephaestus.accounts.sessions.grants.McpCallGrant;
import de.tum.cit.aet.hephaestus.accounts.sessions.grants.McpScope;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;
import org.springframework.http.MediaType;
import org.springframework.web.servlet.function.HandlerFilterFunction;
import org.springframework.web.servlet.function.HandlerFunction;
import org.springframework.web.servlet.function.ServerRequest;
import org.springframework.web.servlet.function.ServerResponse;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Answers a call of a tool whose scope the grant lacks with 403 {@code insufficient_scope} before the MCP server runs
 * it, so the client can ask the admin for that scope (ADR 0110 decision 14). It runs after {@link McpRequestGuard},
 * which leaves the checked grant on the request, and after {@link McpRequestSizeFilter}, whose request lets the MCP
 * transport read the body again.
 */
final class McpScopeFilter implements HandlerFilterFunction<ServerResponse, ServerResponse> {

    private final McpToolScopes scopes;
    private final JsonMapper jsonMapper;
    private final McpRequestGuard grantGuard;

    McpScopeFilter(McpToolScopes scopes, JsonMapper jsonMapper, McpRequestGuard grantGuard) {
        this.scopes = scopes;
        this.jsonMapper = jsonMapper;
        this.grantGuard = grantGuard;
    }

    @Override
    public ServerResponse filter(ServerRequest request, HandlerFunction<ServerResponse> next) throws Exception {
        Set<McpScope> held = request.attribute(McpCallGrant.ATTRIBUTE)
                .filter(McpCallGrant.class::isInstance)
                .map(McpCallGrant.class::cast)
                .map(McpCallGrant::scopes)
                .orElse(Set.of());
        if (held.containsAll(scopes.offered())) {
            return next.handle(request);
        }
        byte[] body = request.servletRequest().getInputStream().readAllBytes();
        Charset charset =
                request.headers().contentType().map(MediaType::getCharset).orElse(StandardCharsets.UTF_8);
        Optional<McpScope> missing = missingScope(new String(body, charset), held);
        if (missing.isPresent()) {
            return grantGuard.insufficientScope(request.pathVariable("workspaceSlug"), missing.get());
        }
        return next.handle(request);
    }

    /**
     * The scope that a JSON-RPC message, or the first such message of a batch, needs and the grant lacks. It reads the
     * body as the MCP server does, as text in the request's charset with malformed bytes replaced, so the two cannot
     * see different messages. A body that is not JSON goes on to the server's own refusal; the tool invocation checks
     * the scope again in any case.
     */
    private Optional<McpScope> missingScope(String body, Set<McpScope> held) {
        JsonNode content;
        try {
            content = jsonMapper.readTree(body);
        } catch (JacksonException malformed) {
            return Optional.empty();
        }
        Stream<JsonNode> messages = content.isArray() ? content.valueStream() : Stream.of(content);
        return messages.filter(
                        message -> "tools/call".equals(message.path("method").asString("")))
                .map(call -> scopes.of(call.path("params").path("name").asString("")))
                .flatMap(Optional::stream)
                .filter(needed -> !held.contains(needed))
                .findFirst();
    }
}
