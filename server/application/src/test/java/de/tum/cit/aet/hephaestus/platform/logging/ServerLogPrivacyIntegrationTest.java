package de.tum.cit.aet.hephaestus.platform.logging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Locale;
import java.util.Objects;
import java.util.logging.Handler;
import java.util.logging.LogManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;
import org.slf4j.LoggerFactory;
import org.slf4j.bridge.SLF4JBridgeHandler;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.context.request.async.WebAsyncTask;

/** Framework boundaries that write request or row content before application code sees the failure. */
@ResourceLock(Resources.SYSTEM_OUT)
class ServerLogPrivacyIntegrationTest extends BaseIntegrationTest {

    private static final String TOMCAT_PARSER = "org.apache.coyote.http11.Http11Processor";

    @Autowired
    private JdbcTemplate jdbc;

    @LocalServerPort
    private int port;

    private Handler[] inheritedRootHandlers = new Handler[0];

    private record Rejection(String sqlState, String message) {}

    @Test
    void shouldKeepRejectedRowValuesOutOfTheDriverMessage() {
        var owner = PostgreSQLTestContainer.ownerJdbc();
        // A schema of its own, so the checks of the public schema beside this one never see the table.
        // PostgreSQL names the refused value only to a role that may read the column.
        owner.execute("""
                CREATE SCHEMA log_privacy_fixture;
                CREATE TABLE log_privacy_fixture.canary (email text CONSTRAINT uq_log_privacy_canary UNIQUE);
                GRANT USAGE ON SCHEMA log_privacy_fixture TO hephaestus_app;
                GRANT SELECT, INSERT ON log_privacy_fixture.canary TO hephaestus_app
                """);
        try {
            Rejection rejection = Objects.requireNonNull(jdbc.execute((ConnectionCallback<Rejection>) connection -> {
                try (Statement statement = connection.createStatement()) {
                    String insert = "INSERT INTO log_privacy_fixture.canary VALUES ('private-row-canary@example.test')";
                    statement.execute(insert);
                    try {
                        statement.execute(insert);
                        throw new IllegalStateException("the second insert was not rejected");
                    } catch (SQLException duplicate) {
                        return new Rejection(
                                Objects.requireNonNull(duplicate.getSQLState()),
                                Objects.requireNonNull(duplicate.getMessage()));
                    }
                }
            }));

            assertThat(rejection.sqlState()).isEqualTo("23505");
            assertThat(rejection.message()).contains("uq_log_privacy_canary").doesNotContain("private-row-canary");
        } finally {
            owner.execute("DROP SCHEMA log_privacy_fixture CASCADE");
        }
    }

    @Test
    void shouldKeepTheRawTargetOfAnUnparseableRequestOutOfTheLog() throws IOException {
        assertTomcatParserKeepsTheTargetOutOfTheLog();
    }

    /**
     * The parser privacy boundary remains testable when an earlier context left the JVM logging bridge absent.
     */
    @Test
    void shouldKeepTheRawTargetOutOfTheLogAfterTheTestRemovedTheLoggingBridge() throws IOException {
        SLF4JBridgeHandler.uninstall();
        assertThat(SLF4JBridgeHandler.isInstalled()).isFalse();
        assertTomcatParserKeepsTheTargetOutOfTheLog();
    }

    @Test
    @ExtendWith(OutputCaptureExtension.class)
    @SuppressWarnings("removal") // The test still covers RestTemplate, which Spring Security 7.2 reads through.
    void shouldKeepDecodedBodiesOutOfTheLogWhenSpringWebDebugIsEnabled(CapturedOutput output) throws Exception {
        String requestMarker = "mvc-body-canary";
        String responseMarker = requestMarker.toUpperCase(Locale.ROOT);
        var mvc = MockMvcBuilders.standaloneSetup(new PrivacyProbeController())
                .setControllerAdvice(new PrivacyProbeAdvice())
                .build();
        Logger springWeb = (Logger) LoggerFactory.getLogger("org.springframework.web");
        Level previous = springWeb.getLevel();
        springWeb.setLevel(Level.DEBUG);
        try {
            mvc.perform(post("/log-privacy-probe")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"marker\":\"" + requestMarker + "\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.marker").value(responseMarker));

            // A ResponseEntity return takes another body processor than a bare body, with its own logger.
            String entityMarker = "mvc-entity-canary";
            String entityResponseMarker = entityMarker.toUpperCase(Locale.ROOT);
            mvc.perform(post("/log-privacy-probe-entity")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"marker\":\"" + entityMarker + "\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.marker").value(entityResponseMarker));

            // An asynchronous handler's result is resumed by the handler adapter, under its own logger.
            String asyncMarker = "mvc-async-canary";
            String asyncResponseMarker = asyncMarker.toUpperCase(Locale.ROOT);
            MvcResult started = mvc.perform(post("/log-privacy-probe-async")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"marker\":\"" + asyncMarker + "\"}"))
                    .andExpect(request().asyncStarted())
                    .andReturn();
            mvc.perform(asyncDispatch(started))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.marker").value(asyncResponseMarker));

            // A rejected request's exception quotes the rejected value, and the exception resolver logs it.
            String rejectedMarker = "mvc-rejected-canary";
            mvc.perform(post("/log-privacy-probe-rejected")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"marker\":\"" + rejectedMarker + "\"}"))
                    .andExpect(status().isBadRequest());

            String vendorUri = "https://vendor.example/token";
            String restClientMarker = "rest-client-canary";
            RestClient.Builder restClient = RestClient.builder();
            MockRestServiceServer restClientServer =
                    MockRestServiceServer.bindTo(restClient).build();
            restClientServer.expect(requestTo(vendorUri)).andRespond(withSuccess());
            restClient
                    .build()
                    .post()
                    .uri(vendorUri)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(new BodyDTO(restClientMarker))
                    .retrieve()
                    .toBodilessEntity();
            restClientServer.verify();

            String restTemplateMarker = "rest-template-canary";
            RestTemplate restTemplate = new RestTemplate();
            MockRestServiceServer restTemplateServer =
                    MockRestServiceServer.bindTo(restTemplate).build();
            restTemplateServer.expect(requestTo(vendorUri)).andRespond(withSuccess());
            restTemplate.postForEntity(vendorUri, new BodyDTO(restTemplateMarker), Void.class);
            restTemplateServer.verify();

            assertThat(output.getOut())
                    .contains("Mapped to " + PrivacyProbeController.class.getName() + "#roundTrip(")
                    .doesNotContain(
                            requestMarker,
                            responseMarker,
                            entityMarker,
                            entityResponseMarker,
                            asyncMarker,
                            asyncResponseMarker,
                            rejectedMarker,
                            restClientMarker,
                            restTemplateMarker);
        } finally {
            springWeb.setLevel(previous);
        }
    }

    record BodyDTO(String marker) {}

    record RejectedDTO(@Size(max = 1) String marker) {}

    @TestComponent
    @RestControllerAdvice
    static class PrivacyProbeAdvice {

        @ExceptionHandler(MethodArgumentNotValidException.class)
        ResponseEntity<Void> rejected() {
            return ResponseEntity.badRequest().build();
        }
    }

    @TestComponent
    @RestController
    static class PrivacyProbeController {

        @PostMapping("/log-privacy-probe")
        BodyDTO roundTrip(@RequestBody BodyDTO request) {
            return new BodyDTO(request.marker().toUpperCase(Locale.ROOT));
        }

        @PostMapping("/log-privacy-probe-rejected")
        void reject(@Valid @RequestBody RejectedDTO request) {}

        @PostMapping("/log-privacy-probe-async")
        WebAsyncTask<ResponseEntity<BodyDTO>> roundTripAsync(@RequestBody BodyDTO request) {
            return new WebAsyncTask<>(
                    () -> ResponseEntity.ok(new BodyDTO(request.marker().toUpperCase(Locale.ROOT))));
        }

        @PostMapping("/log-privacy-probe-entity")
        ResponseEntity<BodyDTO> roundTripEntity(@RequestBody BodyDTO request) {
            return ResponseEntity.ok(new BodyDTO(request.marker().toUpperCase(Locale.ROOT)));
        }
    }

    // Tomcat logs through java.util.logging. Its records reach Logback only through a bridge, which is one handler of
    // the JVM-wide root logger. Spring Boot installs that bridge when it initializes the shared Logback context, which
    // a later context in this JVM can find already initialized, and a closing application can remove it. Thus, the
    // check installs exactly one bridge for itself, and each test puts back the root handlers that it found.
    @BeforeEach
    void rememberTheRootLogHandlers() {
        inheritedRootHandlers = LogManager.getLogManager().getLogger("").getHandlers();
    }

    @AfterEach
    void restoreTheRootLogHandlers() {
        var root = LogManager.getLogManager().getLogger("");
        for (Handler handler : root.getHandlers()) root.removeHandler(handler);
        for (Handler handler : inheritedRootHandlers) root.addHandler(handler);
    }

    private void assertTomcatParserKeepsTheTargetOutOfTheLog() throws IOException {
        Logger parser = (Logger) LoggerFactory.getLogger(TOMCAT_PARSER);
        Level shipped = parser.getLevel();
        assertThat(shipped).as("application.yml pins " + TOMCAT_PARSER).isEqualTo(Level.WARN);
        SLF4JBridgeHandler.uninstall();
        SLF4JBridgeHandler.install();
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        parser.addAppender(appender);
        try {
            assertThat(sendUnparseableRequest()).startsWith("HTTP/1.1 400");
            assertThat(appender.list).isEmpty();

            // Unbounded, the same logger receives the target: the pinned name is the one Tomcat uses.
            parser.setLevel(Level.DEBUG);
            assertThat(Objects.requireNonNull(LogManager.getLogManager().getLogger(TOMCAT_PARSER))
                            .isLoggable(java.util.logging.Level.FINE))
                    .as("Tomcat's java.util.logging logger follows the Logback level")
                    .isTrue();
            assertThat(sendUnparseableRequest()).startsWith("HTTP/1.1 400");
            assertThat(appender.list)
                    .anySatisfy(event -> assertThat(event.getThrowableProxy())
                            .isNotNull()
                            .satisfies(thrown -> assertThat(thrown.getMessage()).contains("private-token-canary")));
        } finally {
            parser.setLevel(shipped);
            parser.detachAppender(appender);
            appender.stop();
        }
    }

    private String sendUnparseableRequest() throws IOException {
        try (Socket socket = new Socket("localhost", port)) {
            OutputStream out = socket.getOutputStream();
            out.write(("GET /unsubscribe?token=private-token-canary{} HTTP/1.1\r\n"
                            + "Host: localhost\r\nConnection: close\r\n\r\n")
                    .getBytes(StandardCharsets.US_ASCII));
            out.flush();
            InputStream in = socket.getInputStream();
            return new String(in.readAllBytes(), StandardCharsets.US_ASCII);
        }
    }
}
