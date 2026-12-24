package de.tum.cit.aet.hephaestus.accounts.mcp;

import de.tum.cit.aet.hephaestus.accounts.auth.mcp.McpCallGrant;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import java.io.ByteArrayInputStream;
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
 * which leaves the checked grant on the request.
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
        byte[] body = request.body(byte[].class);
        Charset charset =
                request.headers().contentType().map(MediaType::getCharset).orElse(StandardCharsets.UTF_8);
        Optional<McpScope> missing = missingScope(new String(body, charset), held);
        if (missing.isPresent()) {
            return grantGuard.insufficientScope(request.pathVariable("workspaceSlug"), missing.get());
        }
        // The servlet stream is read once, and the MCP transport reads that stream and not the request's body() copy.
        return next.handle(
                ServerRequest.create(new ReplayedBody(request.servletRequest(), body), request.messageConverters()));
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

    private static final class ReplayedBody extends HttpServletRequestWrapper {
        private final ByteArrayInputStream body;

        private ReplayedBody(HttpServletRequest request, byte[] body) {
            super(request);
            this.body = new ByteArrayInputStream(body);
        }

        @Override
        public ServletInputStream getInputStream() {
            return new ServletInputStream() {
                @Override
                public int read() {
                    return body.read();
                }

                @Override
                public int read(byte[] buffer, int offset, int length) {
                    return body.read(buffer, offset, length);
                }

                @Override
                public boolean isFinished() {
                    return body.available() == 0;
                }

                @Override
                public boolean isReady() {
                    return true;
                }

                @Override
                public void setReadListener(ReadListener listener) {
                    throw new IllegalStateException("The body of this request is read synchronously");
                }
            };
        }
    }
}
