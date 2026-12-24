package de.tum.cit.aet.hephaestus.accounts.mcp;

import de.tum.cit.aet.hephaestus.accounts.auth.mcp.McpCallGrant;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import java.io.ByteArrayInputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.http.MediaType;
import org.springframework.web.servlet.function.HandlerFilterFunction;
import org.springframework.web.servlet.function.HandlerFunction;
import org.springframework.web.servlet.function.ServerRequest;
import org.springframework.web.servlet.function.ServerResponse;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Answers a call of a write tool under a grant without {@code practices:write} with 403 {@code insufficient_scope}
 * before the MCP server runs it, so the client can ask the admin for that scope (ADR 0110 decision 14). It runs after
 * {@link McpRequestGuard}, which leaves the checked grant on the request.
 */
final class McpWriteScopeFilter implements HandlerFilterFunction<ServerResponse, ServerResponse> {

    private final Set<String> writeTools;
    private final JsonMapper jsonMapper;
    private final McpRequestGuard grantGuard;

    McpWriteScopeFilter(List<McpTool> tools, JsonMapper jsonMapper, McpRequestGuard grantGuard) {
        this.writeTools = tools.stream()
                .filter(McpTool::writes)
                .map(tool -> tool.definition().name())
                .collect(Collectors.toUnmodifiableSet());
        this.jsonMapper = jsonMapper;
        this.grantGuard = grantGuard;
    }

    @Override
    public ServerResponse filter(ServerRequest request, HandlerFunction<ServerResponse> next) throws Exception {
        boolean writes = request.attribute(McpCallGrant.ATTRIBUTE)
                .filter(McpCallGrant.class::isInstance)
                .map(McpCallGrant.class::cast)
                .map(McpCallGrant::writes)
                .orElse(false);
        if (writes || writeTools.isEmpty()) {
            return next.handle(request);
        }
        byte[] body = request.body(byte[].class);
        Charset charset =
                request.headers().contentType().map(MediaType::getCharset).orElse(StandardCharsets.UTF_8);
        if (callsAWriteTool(new String(body, charset))) {
            return grantGuard.insufficientWriteScope(request.pathVariable("workspaceSlug"));
        }
        // The servlet stream is read once, and the MCP transport reads that stream and not the request's body() copy.
        return next.handle(
                ServerRequest.create(new ReplayedBody(request.servletRequest(), body), request.messageConverters()));
    }

    /**
     * A JSON-RPC message, or a batch of them, that calls a write tool. It reads the body as the MCP server does, as text
     * in the request's charset with malformed bytes replaced, so the two cannot see different messages. A body that is not JSON goes on to
     * the server's own refusal; the tool invocation checks the scope again in any case.
     */
    private boolean callsAWriteTool(String body) {
        JsonNode message;
        try {
            message = jsonMapper.readTree(body);
        } catch (JacksonException malformed) {
            return false;
        }
        if (message.isArray()) {
            for (JsonNode element : message) {
                if (callsAWriteTool(element)) {
                    return true;
                }
            }
            return false;
        }
        return callsAWriteTool(message);
    }

    private boolean callsAWriteTool(JsonNode message) {
        return "tools/call".equals(message.path("method").asString(""))
                && writeTools.contains(message.path("params").path("name").asString(""));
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
