package de.tum.cit.aet.hephaestus.accounts.clients.mcp;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletInputStream;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.servlet.function.ServerRequest;
import org.springframework.web.servlet.function.ServerResponse;

class McpRequestSizeFilterTest extends BaseUnitTest {

    private static final int LIMIT = McpRequestSizeFilter.MAX_BODY_BYTES;

    private final McpRequestSizeFilter filter = new McpRequestSizeFilter();
    private final AtomicInteger served = new AtomicInteger();

    @Test
    void shouldRefuseADeclaredLengthOverTheLimitWithoutReadingTheBody() throws Exception {
        var request = new CountedRequest(LIMIT + 1L, true);

        assertThat(statusOf(request)).isEqualTo(HttpStatus.CONTENT_TOO_LARGE.value());

        assertThat(served).hasValue(0);
        assertThat(request.read).hasValue(0);
    }

    @Test
    void shouldStopReadingABodyWithoutALengthAtTheLimit() throws Exception {
        var request = new CountedRequest(3L * LIMIT, false);

        assertThat(statusOf(request)).isEqualTo(HttpStatus.CONTENT_TOO_LARGE.value());

        assertThat(served).hasValue(0);
        assertThat(request.read).hasValue(LIMIT + 1L);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldGiveEachReaderTheWholeBodyAtTheLimit(boolean declared) throws Exception {
        var request = ServerRequest.create(new CountedRequest(LIMIT, declared), List.of());

        filter.filter(request, passed -> {
            for (int reader = 0; reader < 2; reader++) {
                assertThat(passed.servletRequest().getInputStream().readAllBytes())
                        .hasSize(LIMIT)
                        .containsOnly('x');
            }
            served.incrementAndGet();
            return ServerResponse.ok().build();
        });

        assertThat(served).hasValue(1);
    }

    private int statusOf(CountedRequest request) throws Exception {
        return filter.filter(ServerRequest.create(request, List.of()), passed -> {
                    served.incrementAndGet();
                    return ServerResponse.ok().build();
                })
                .statusCode()
                .value();
    }

    /** A request whose body is {@code length} letters, and that counts the bytes that were read of it. */
    private static final class CountedRequest extends MockHttpServletRequest {
        private final AtomicLong read = new AtomicLong();
        private final long length;
        private final boolean declared;

        private CountedRequest(long length, boolean declared) {
            super("POST", "/api/workspaces/lab/mcp");
            this.length = length;
            this.declared = declared;
        }

        @Override
        public long getContentLengthLong() {
            return declared ? length : -1;
        }

        @Override
        public ServletInputStream getInputStream() {
            return new ServletInputStream() {
                @Override
                public int read() {
                    if (isFinished()) return -1;
                    read.incrementAndGet();
                    return 'x';
                }

                @Override
                public int read(byte[] buffer, int offset, int count) {
                    if (isFinished()) return -1;
                    int given = (int) Math.min(count, length - read.get());
                    Arrays.fill(buffer, offset, offset + given, (byte) 'x');
                    read.addAndGet(given);
                    return given;
                }

                @Override
                public boolean isFinished() {
                    return read.get() == length;
                }

                @Override
                public boolean isReady() {
                    return true;
                }

                @Override
                public void setReadListener(ReadListener listener) {
                    throw new IllegalStateException("The body is read synchronously");
                }
            };
        }
    }
}
