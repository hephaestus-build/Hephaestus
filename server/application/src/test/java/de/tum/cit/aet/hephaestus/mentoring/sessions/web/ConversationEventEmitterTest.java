package de.tum.cit.aet.hephaestus.mentoring.sessions.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import jakarta.servlet.http.HttpServletResponse;
import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.apache.catalina.startup.Tomcat;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.support.AnnotationConfigWebApplicationContext;
import org.springframework.web.servlet.DispatcherServlet;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyEmitter.DataWithMediaType;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/** A live stream on a real connection of Tomcat, whose classes the emitter opens. */
@Tag("unit")
class ConversationEventEmitterTest {
    /** More than both socket buffers hold, so that a client that does not read stops the write. */
    private static final int MORE_THAN_THE_BUFFERS = 32 * 1024 * 1024;

    private final Tomcat tomcat = new Tomcat();
    private final Streams streams = new Streams();

    @Configuration(proxyBeanMethods = false)
    @EnableWebMvc
    static class Web {}

    @RestController
    static class Streams {
        private final CompletableFuture<ConversationEventEmitter> opened = new CompletableFuture<>();

        @GetMapping(path = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
        SseEmitter open(HttpServletResponse response) {
            response.setHeader("X-Accel-Buffering", "no");
            var emitter = new ConversationEventEmitter(response);
            opened.complete(emitter);
            return emitter;
        }
    }

    @BeforeEach
    void start(@TempDir Path directory) throws Exception {
        tomcat.setBaseDir(directory.toString());
        tomcat.setHostname(InetAddress.getLoopbackAddress().getHostAddress());
        tomcat.setPort(0);
        var web = new AnnotationConfigWebApplicationContext();
        web.register(Web.class);
        web.addBeanFactoryPostProcessor(beans -> beans.registerSingleton("streams", streams));
        var servlet = Tomcat.addServlet(tomcat.addContext("", null), "web", new DispatcherServlet(web));
        servlet.setAsyncSupported(true);
        servlet.addMapping("/");
        tomcat.getConnector();
        tomcat.start();
    }

    @AfterEach
    void stop() throws Exception {
        tomcat.stop();
        tomcat.destroy();
    }

    @Test
    void shouldSendTheHeadersBeforeTheFirstEventAndThenEachEvent() throws Exception {
        try (var client = connect()) {
            var in = new BufferedInputStream(client.getInputStream());

            assertThat(headers(in)).startsWith("HTTP/1.1 200").contains("X-Accel-Buffering: no");

            var emitter = emitter();
            assertThat(emitter.awaitInstalled(Duration.ofSeconds(10))).isTrue();
            emitter.send(text("data:one\n\n"));
            assertThat(until(in, "data:one\n\n")).contains("data:one");
        }
    }

    /** The caller holds the lock of the history, so a page that does not read must not hold it for long. */
    @Test
    void shouldCloseTheConnectionOfAClientThatDoesNotReadInsteadOfWaitingForIt() throws Exception {
        try (var client = connect()) {
            var in = new BufferedInputStream(client.getInputStream());
            headers(in);
            var emitter = emitter();
            assertThat(emitter.awaitInstalled(Duration.ofSeconds(10))).isTrue();

            var sending = CompletableFuture.runAsync(() -> assertThatThrownBy(
                            () -> emitter.send(text("x".repeat(MORE_THAN_THE_BUFFERS))))
                    .isInstanceOf(SocketTimeoutException.class));

            sending.get(20, TimeUnit.SECONDS);
            assertThat(rest(in)).isLessThan(MORE_THAN_THE_BUFFERS);
        }
    }

    private Socket connect() throws IOException {
        var client = new Socket();
        client.setReceiveBufferSize(8 * 1024);
        client.setSoTimeout(20_000);
        client.connect(new InetSocketAddress(
                InetAddress.getLoopbackAddress(), tomcat.getConnector().getLocalPort()));
        client.getOutputStream()
                .write("GET /stream HTTP/1.1\r\nHost: localhost\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
        return client;
    }

    private ConversationEventEmitter emitter() throws Exception {
        return Objects.requireNonNull(streams.opened.get(10, TimeUnit.SECONDS));
    }

    private static Set<DataWithMediaType> text(String words) {
        return Set.of(new DataWithMediaType(words, MediaType.TEXT_PLAIN));
    }

    private static String headers(InputStream in) throws IOException {
        return until(in, "\r\n\r\n");
    }

    private static String until(InputStream in, String end) throws IOException {
        var read = new StringBuilder();
        while (read.indexOf(end) < 0) {
            int next = in.read();
            if (next < 0) throw new IOException("The stream ended after: " + read);
            read.append((char) next);
        }
        return read.toString();
    }

    /** How much still arrives until the connection ends. A reset ends it too. */
    private static long rest(InputStream in) throws IOException {
        try {
            return in.transferTo(OutputStream.nullOutputStream());
        } catch (SocketException _) {
            return 0;
        }
    }
}
