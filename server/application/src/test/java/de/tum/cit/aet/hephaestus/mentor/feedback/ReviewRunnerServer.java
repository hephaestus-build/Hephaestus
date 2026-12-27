package de.tum.cit.aet.hephaestus.mentor.feedback;

import static org.mockito.Mockito.mock;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import de.tum.cit.aet.hephaestus.agentruns.attempt.AttemptJwt;
import de.tum.cit.aet.hephaestus.agentruns.gateway.SandboxRun;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunAuthority;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunFence;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunKind;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.claim.AgentSandboxKind;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.claim.AgentSandboxes;
import de.tum.cit.aet.hephaestus.aimodels.proxy.JobTokens;
import de.tum.cit.aet.hephaestus.mentor.handler.CompositionAdmissions;
import de.tum.cit.aet.hephaestus.mentor.proxy.ResultAdmissionController;
import de.tum.cit.aet.hephaestus.platform.errors.GlobalControllerAdvice;
import de.tum.cit.aet.hephaestus.reviews.handler.ResultAdmissionService.AdmissionIdentity;
import de.tum.cit.aet.hephaestus.reviews.handler.ResultCorrections;
import de.tum.cit.aet.hephaestus.reviews.job.AttemptCaptureFailures;
import de.tum.cit.aet.hephaestus.reviews.job.AttemptServerErrors;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewRunKind;
import de.tum.cit.aet.hephaestus.reviews.step.ReviewStepFixtures;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationContext;
import org.springframework.core.MethodParameter;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.security.core.Authentication;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;
import tools.jackson.databind.json.JsonMapper;

/**
 * The routes that the review runner calls in one attempt, over the application's own beans, on a local port. It stands
 * in for the gateway's sign-in only: each request is the attempt's. {@link #run} starts the real runner against it.
 */
final class ReviewRunnerServer implements AutoCloseable {
    private static final Path DRIVER = Path.of("src/test/resources/agent/review-workspace.ts");

    private final HttpServer server;
    private final MockMvc routes;
    private final JsonMapper mapper;
    private final AdmissionIdentity attempt;
    private final Authentication credential;

    ReviewRunnerServer(ApplicationContext context, AdmissionIdentity attempt) throws IOException {
        this.attempt = attempt;
        this.mapper = context.getBean(JsonMapper.class);
        int epoch = ReviewRunKind.epoch(attempt.attempt());
        var now = Instant.now();
        var ends = now.plusSeconds(600);
        this.credential = JobTokens.signedIn(new AttemptJwt(
                AttemptJwt.Kind.REVIEW,
                attempt.jobId(),
                attempt.workspaceId(),
                epoch,
                attempt.runId(),
                Set.of("llm_proxy"),
                "test",
                now,
                ends,
                ends));
        var run = new SandboxRun(
                new AgentSandboxes.LiveSandbox(
                        UUID.randomUUID(), attempt.workspaceId(), "review", AgentSandboxKind.REVIEW),
                new AgentRunFence(attempt.runId(), attempt.workspaceId(), epoch),
                AgentRunKind.REVIEW,
                epoch);
        this.routes = MockMvcBuilders.standaloneSetup(
                        ReviewStepFixtures.controller(context),
                        new ResultAdmissionController(
                                context.getBean(CompositionAdmissions.class),
                                mock(AttemptCaptureFailures.class),
                                mock(AttemptServerErrors.class),
                                context.getBean(AgentRunAuthority.class),
                                context.getBean(ResultCorrections.class)))
                .setControllerAdvice(new GlobalControllerAdvice())
                .setMessageConverters(new JacksonJsonHttpMessageConverter(mapper))
                .setCustomArgumentResolvers(new HandlerMethodArgumentResolver() {
                    @Override
                    public boolean supportsParameter(MethodParameter parameter) {
                        return parameter.getParameterType() == SandboxRun.class;
                    }

                    @Override
                    public Object resolveArgument(
                            MethodParameter parameter,
                            @Nullable ModelAndViewContainer container,
                            NativeWebRequest request,
                            @Nullable WebDataBinderFactory binders) {
                        return run;
                    }
                })
                .build();
        this.server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", this::answer);
        server.start();
    }

    private void answer(HttpExchange exchange) throws IOException {
        try (exchange) {
            String path = exchange.getRequestURI().getPath();
            var response = routes.perform(MockMvcRequestBuilders.post(path)
                            .principal(credential)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(exchange.getRequestBody().readAllBytes()))
                    .andReturn()
                    .getResponse();
            byte[] body = response.getContentAsByteArray();
            if (response.getContentType() != null)
                exchange.getResponseHeaders().set("Content-Type", response.getContentType());
            exchange.sendResponseHeaders(response.getStatus(), body.length == 0 ? -1 : body.length);
            if (body.length > 0) exchange.getResponseBody().write(body);
        } catch (Exception failure) {
            throw new IOException("The route " + exchange.getRequestURI() + " failed", failure);
        }
    }

    /**
     * Runs the review runner in {@code workspace} until it ends.
     *
     * @param sessions what the model's session of each practice does, by the slug of the practice
     * @return the exit code of the runner
     */
    int run(Path workspace, Map<String, ?> sessions) throws IOException, InterruptedException {
        String url = "http://127.0.0.1:" + server.getAddress().getPort();
        var process = new ProcessBuilder(
                        "node",
                        DRIVER.toString(),
                        workspace.toString(),
                        url,
                        Objects.requireNonNull(attempt.runId()).toString())
                .redirectError(ProcessBuilder.Redirect.INHERIT)
                .redirectOutput(ProcessBuilder.Redirect.INHERIT)
                .start();
        try (var input = process.getOutputStream()) {
            input.write(mapper.writeValueAsBytes(sessions));
        }
        try {
            if (!process.waitFor(2, TimeUnit.MINUTES))
                throw new IllegalStateException("The review runner did not finish within two minutes");
            return process.exitValue();
        } finally {
            process.destroyForcibly();
        }
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
