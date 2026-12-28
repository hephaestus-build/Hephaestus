package de.tum.cit.aet.hephaestus.agentruns.gateway;

import de.tum.cit.aet.hephaestus.agentruns.runtime.SandboxOutputArchive;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.headers.Header;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.media.Content;
import io.swagger.v3.oas.models.media.IntegerSchema;
import io.swagger.v3.oas.models.media.MediaType;
import io.swagger.v3.oas.models.media.ObjectSchema;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.media.StringSchema;
import io.swagger.v3.oas.models.parameters.HeaderParameter;
import io.swagger.v3.oas.models.parameters.Parameter;
import io.swagger.v3.oas.models.parameters.PathParameter;
import io.swagger.v3.oas.models.responses.ApiResponse;
import io.swagger.v3.oas.models.responses.ApiResponses;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springframework.http.HttpHeaders;

/**
 * Adds to the description of the sandbox routes what no controller states itself: the credential and the run headers,
 * and the answers of the gateway's filters and of {@link AgentGatewayErrors}. A controller declares the answers that
 * only its own routes give.
 */
final class AgentGatewayContract implements OpenApiCustomizer {

    /** The most bytes that a request body may hold. A route without it has no bound of the gateway. */
    static final String BODY_LIMIT = "x-body-limit-bytes";

    /** The property that sets the limit; absent for a limit that the server fixes. */
    static final String BODY_LIMIT_PROPERTY = "x-body-limit-property";

    private static final String MODEL_ROUTES = "/internal/llm/";
    private static final String RUN_ROUTES = "/internal/agent/runs/{runId}/";

    private static final String TURN_ROUTES = RUN_ROUTES + "turn/";

    private static final String TOKEN = "sandboxToken";
    private static final String PROBLEM = "Problem";

    private final List<Class<?>> controllers;
    private final GatewayLimits limits;

    AgentGatewayContract(List<Class<?>> controllers, GatewayLimits limits) {
        this.controllers = controllers;
        this.limits = limits;
    }

    @Override
    public void customise(OpenAPI description) {
        var components = description.getComponents();
        // springdoc puts the title, the server, the tags and the credentials of the public API on every group.
        description.info(new Info()
                .title("Hephaestus agent gateway")
                .version("unversioned")
                .description("Every HTTP route that a sandbox calls. It is internal: a sandbox reaches it only on the"
                        + " gateway connector, and the public API does not contain it. The Spring answers to a request"
                        + " that matches no operation here (404, 405, 406 and 415) are not listed."));
        description.setServers(null);
        description.setTags(null);
        description.setSecurity(List.of(new SecurityRequirement().addList(TOKEN)));
        components.setSecuritySchemes(new LinkedHashMap<>(Map.of(
                TOKEN,
                new SecurityScheme()
                        .type(SecurityScheme.Type.HTTP)
                        .scheme("bearer")
                        .bearerFormat("JWT")
                        .description(
                                "The token of the sandbox. It works only from the address of the live sandbox."))));

        new DeclaredFields(components.getSchemas()).require(controllers);
        endOutcomes(components.getSchemas());
        components.addSchemas(PROBLEM, problem());
        description
                .getPaths()
                .forEach((path, item) -> item.readOperations().forEach(operation -> {
                    // springdoc numbers equal method names in the order that it meets them, so the names are not
                    // stable.
                    operation.setOperationId(null);
                    operation.setTags(null);
                    answers(path, operation);
                    runHeaders(path, operation);
                }));
    }

    /** {@link AgentRunController#end} takes the outcome as text and refuses any other value. */
    @SuppressWarnings("rawtypes")
    private static void endOutcomes(Map<String, Schema> schemas) {
        var outcome = new StringSchema();
        Stream.of(SandboxRunKind.Outcome.values())
                .map(SandboxRunKind.Outcome::value)
                .forEach(outcome::addEnumItem);
        outcome.addEnumItem(AgentRunController.UNISOLATED);
        Objects.requireNonNull(schemas.get(AgentRunController.End.class.getSimpleName()))
                .addProperty("outcome", outcome);
    }

    private void answers(String path, Operation operation) {
        boolean model = path.startsWith(MODEL_ROUTES);
        var answers = operation.getResponses();
        if (operation.getRequestBody() != null || !onlyPath(operation))
            add(answers, 400, problem("The body, a header or a parameter is missing or not valid"));
        add(
                answers,
                401,
                empty("The token is missing or not valid, or the sandbox is not live"
                        + (model ? ", or a run header is missing or not valid" : "")));
        if (model) add(answers, 403, empty("This sandbox may not call this route"));
        boolean turn = path.startsWith(TURN_ROUTES);
        // A turn route answers a run of another kind as a lost claim, and any run can renew its lease.
        boolean anyKind = turn || path.equals(RUN_ROUTES + "lease");
        if (path.startsWith(RUN_ROUTES))
            add(
                    answers,
                    404,
                    problem("The run is not one of this sandbox, or a run header is missing, is not valid or does not"
                            + " agree with the path"
                            + (anyKind ? "" : ", or the run is of a kind that does not have this route")));
        var conflict = problem("The claim no longer holds the run, the run's authority changed, or another write came"
                + " first. A sandbox stops the run"
                + (turn
                        ? ". A run that is not of a conversation gets the same answer. With the member stop, the turn"
                                + " stopped: the sandbox may only end it"
                        : ""));
        if (model) conflict.getContent().addMediaType("text/plain", new MediaType().schema(new StringSchema()));
        add(answers, 409, conflict);
        add(
                answers,
                429,
                problem("Too many requests, or too many body bytes in flight")
                        .addHeaderObject(HttpHeaders.RETRY_AFTER, seconds("Seconds to wait")));
        add(answers, 500, problem("An error of the server"));
        add(
                answers,
                503,
                problem("The server cannot answer now. A sandbox calls again")
                        .addHeaderObject(
                                HttpHeaders.RETRY_AFTER, seconds("Seconds to wait, when the server names them")));
        var limit = bodyLimit(path);
        if (limit != null && operation.getRequestBody() != null) {
            add(answers, 411, empty("The body has no Content-Length"));
            add(answers, 413, empty("The body is larger than " + BODY_LIMIT));
            operation.addExtension(BODY_LIMIT, limit.bytes());
            if (limit.configurable())
                operation.addExtension(BODY_LIMIT_PROPERTY, "hephaestus.sandbox.gateway.max-request-bytes");
        }
    }

    private static boolean onlyPath(Operation operation) {
        return operation.getParameters() == null
                || operation.getParameters().stream().allMatch(parameter -> "path".equals(parameter.getIn()));
    }

    private static void add(ApiResponses answers, int status, ApiResponse answer) {
        answers.putIfAbsent(Integer.toString(status), answer);
    }

    /** @param configurable whether the operator sets it; the description then holds the default */
    private record BodyLimit(long bytes, boolean configurable) {}

    /** The bounds that the filter chains of the model gateway put on each route; a test holds the two together. */
    private @Nullable BodyLimit bodyLimit(String path) {
        if (path.equals(RUN_ROUTES + "runtime/result"))
            return new BodyLimit(SandboxOutputArchive.MAX_OUTPUT_BYTES, false);
        if (path.equals(TURN_ROUTES + "partial")) return new BodyLimit(GatewayLimits.MAX_TURN_UPDATE_BYTES, false);
        if (path.equals(RUN_ROUTES + "review/calls") || path.startsWith(RUN_ROUTES + "review/calls/"))
            return new BodyLimit(GatewayLimits.MAX_REVIEW_CALL_BYTES, false);
        if (path.startsWith(TURN_ROUTES) || path.startsWith(MODEL_ROUTES))
            return new BodyLimit(limits.maxRequestBytes(), true);
        return null;
    }

    private static void runHeaders(String path, Operation operation) {
        boolean run = path.startsWith(RUN_ROUTES);
        if (!run && !path.startsWith(MODEL_ROUTES)) return;
        List<Parameter> parameters = new ArrayList<>();
        if (run) parameters.add(new PathParameter().name("runId").required(true).schema(runId()));
        parameters.add(new HeaderParameter()
                .name(SandboxRunArgumentResolver.RUN_HEADER)
                .required(true)
                .description(run ? "The run of the path" : "The run that the sandbox holds")
                .schema(runId()));
        parameters.add(new HeaderParameter()
                .name(SandboxRunArgumentResolver.EPOCH_HEADER)
                .required(true)
                .description("The epoch of the claim, from the run's assignment")
                .schema(text(SandboxRunArgumentResolver.EPOCH_TEXT)));
        if (operation.getParameters() != null) parameters.addAll(operation.getParameters());
        operation.setParameters(parameters);
    }

    private static Schema<?> runId() {
        return text(SandboxRunArgumentResolver.UUID_TEXT);
    }

    private static Schema<?> text(Pattern whole) {
        return new StringSchema().pattern("^" + whole.pattern() + "$");
    }

    private static Header seconds(String description) {
        return new Header().description(description).schema(new IntegerSchema());
    }

    private static ApiResponse empty(String description) {
        return new ApiResponse().description(description);
    }

    private static ApiResponse problem(String description) {
        return empty(description)
                .content(new Content()
                        .addMediaType(
                                "application/problem+json", new MediaType().schema(new Schema<>().$ref(PROBLEM))));
    }

    private static Schema<?> problem() {
        var problem = new ObjectSchema();
        problem.setDescription("An RFC 9457 problem. A refusal can add members, such as reason or stop.");
        for (String text : List.of("type", "title", "detail", "instance"))
            problem.addProperty(text, new StringSchema());
        problem.addProperty("status", new IntegerSchema());
        problem.setRequired(List.of("status", "title"));
        return problem;
    }
}
