package de.tum.cit.aet.hephaestus.accounts.mcp;

import de.tum.cit.aet.hephaestus.platform.web.ProblemResponse;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import java.io.ByteArrayInputStream;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.servlet.function.HandlerFilterFunction;
import org.springframework.web.servlet.function.HandlerFunction;
import org.springframework.web.servlet.function.ServerRequest;
import org.springframework.web.servlet.function.ServerResponse;

/**
 * Answers a request over {@link #MAX_BODY_BYTES} with 413. It runs after {@link McpRequestGuard}, so the workspace, the
 * token, the rate limit and the grant apply first. A body with a {@code Content-Length} over the limit is not read. MCP
 * clients may also send a body without one, so such a body is read up to the limit, and not refused with 411.
 */
final class McpRequestSizeFilter implements HandlerFilterFunction<ServerResponse, ServerResponse> {

    /**
     * The largest calls carry one practice. A tool that takes a practice folder accepts at most 256 KiB of files, and
     * JSON writes a byte of text as at most six, which makes 1.5 MiB. A tool that takes a definition has no limit for the
     * whole of it, only for each field. All fields but {@code appliesWhen} fit together as plain UTF-8, each at its
     * limit. The limits of {@code appliesWhen} alone allow 2,000,000 characters of paths or diff texts, so some valid
     * definitions do not fit.
     */
    static final int MAX_BODY_BYTES = 2 * 1024 * 1024;

    @Override
    public ServerResponse filter(ServerRequest request, HandlerFunction<ServerResponse> next) throws Exception {
        HttpServletRequest servletRequest = request.servletRequest();
        if (servletRequest.getContentLengthLong() > MAX_BODY_BYTES) {
            return tooLarge();
        }
        byte[] body = servletRequest.getInputStream().readNBytes(MAX_BODY_BYTES + 1);
        if (body.length > MAX_BODY_BYTES) {
            return tooLarge();
        }
        return next.handle(ServerRequest.create(new ReadBody(servletRequest, body), request.messageConverters()));
    }

    private static ServerResponse tooLarge() {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(
                HttpStatus.CONTENT_TOO_LARGE,
                "The request body is larger than " + MAX_BODY_BYTES + " bytes. Send a smaller one.");
        return ServerResponse.status(HttpStatus.CONTENT_TOO_LARGE).build((request, response) -> {
            ProblemResponse.write(response, problem);
            return null;
        });
    }

    /** The request with its body in memory. Each reader gets the whole body: the scope filter and the MCP transport. */
    private static final class ReadBody extends HttpServletRequestWrapper {
        private final byte[] content;

        private ReadBody(HttpServletRequest request, byte[] content) {
            super(request);
            this.content = content;
        }

        @Override
        public ServletInputStream getInputStream() {
            var body = new ByteArrayInputStream(content);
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
