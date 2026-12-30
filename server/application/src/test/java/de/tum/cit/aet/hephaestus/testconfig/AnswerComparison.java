package de.tum.cit.aet.hephaestus.testconfig;

import com.networknt.schema.Schema;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SchemaRegistryConfig;
import com.networknt.schema.dialect.OpenApi31;
import de.tum.cit.aet.hephaestus.platform.web.ApiPath;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.core.io.buffer.DataBufferUtils;
import org.springframework.core.io.buffer.DefaultDataBufferFactory;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.server.PathContainer;
import org.springframework.web.reactive.function.client.ClientRequest;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.ExchangeFilterFunction;
import org.springframework.web.reactive.function.client.ExchangeFunction;
import org.springframework.web.util.pattern.PathPattern;
import org.springframework.web.util.pattern.PathPatternParser;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Fails a request whose answer differs from what an OpenAPI 3.1 document declares for its operation: the status, the
 * content type, the required headers, and the fields of a JSON body. A range such as {@code 4XX} declares no status.
 *
 * <p>It is a filter because {@code entityExchangeResultConsumer} sees no answer that a test reads with
 * {@code returnResult} or only by its status. It reads the body of a JSON answer alone and hands the test a copy, so an
 * event stream or a file reaches the test unread.
 */
final class AnswerComparison implements ExchangeFilterFunction {

    private static final String SCHEMAS = "#/components/schemas/";

    private record Operation(HttpMethod method, PathPattern path, JsonNode responses) {

        @Override
        public String toString() {
            return method + " " + path.getPatternString();
        }
    }

    private final JsonNode components;
    private final List<PathPattern> areas;
    private final List<Operation> operations = new ArrayList<>();
    private final Map<String, Schema> schemas = new ConcurrentHashMap<>();
    private final SchemaRegistry registry = SchemaRegistry.withDefaultDialect(
            OpenApi31.getInstance(),
            builder -> builder.schemaRegistryConfig(SchemaRegistryConfig.builder()
                    .formatAssertionsEnabled(true)
                    .locale(Locale.ENGLISH)
                    .build()));

    /** Compares the answers whose path, relative to the API, matches one of {@code areas}. */
    AnswerComparison(JsonNode specification, List<String> areas) {
        JsonNode document = specification.deepCopy();
        this.areas =
                areas.stream().map(PathPatternParser.defaultInstance::parse).toList();
        this.components = document.path("components");
        Set<String> extended = document.findValues("allOf").stream()
                .flatMap(JsonNode::valueStream)
                .map(part -> part.path("$ref").asString(""))
                .collect(Collectors.toSet());
        // Bind before closing so that a tagged union evaluates the properties of its selected variant.
        for (JsonNode variants : document.findParents("discriminator")) bindVariants((ObjectNode) variants);
        for (var component : components.path("schemas").properties()) {
            if (!extended.contains(SCHEMAS + component.getKey())) close((ObjectNode) component.getValue());
        }
        for (var path : document.path("paths").properties()) {
            for (var operation : path.getValue().properties()) {
                operations.add(new Operation(
                        HttpMethod.valueOf(operation.getKey().toUpperCase(Locale.ROOT)),
                        PathPatternParser.defaultInstance.parse(path.getKey()),
                        operation.getValue().path("responses")));
            }
        }
        // As the server does: /connections/catalog is not a connection with the id "catalog".
        operations.sort(Comparator.comparing(Operation::path));
    }

    /**
     * JSON Schema allows a property that a schema does not name, and so does a client. An answer must not have one. The
     * generated document names each record, so an object with properties is always a component. A component that others
     * extend with {@code allOf} stays open, and the extending component closes the whole.
     */
    private static void close(ObjectNode component) {
        if (component.has("allOf")) {
            component.put("unevaluatedProperties", false);
        } else if (component.has("properties") && !component.has("additionalProperties")) {
            component.put("additionalProperties", false);
        }
    }

    /**
     * The validator accepts a body that fits any one variant, also when its discriminator names another. So each value of
     * the discriminator asks for the variant that it maps to.
     */
    private static void bindVariants(ObjectNode schema) {
        JsonNode mapping = schema.path("discriminator").path("mapping");
        if (!schema.has("oneOf") || mapping.isEmpty()) return;
        String property = schema.path("discriminator").path("propertyName").asString();
        schema.remove(List.of("oneOf", "discriminator"));
        ArrayNode rules = schema.withArray("allOf");
        ObjectNode known = rules.addObject();
        known.putArray("required").add(property);
        ArrayNode values = known.putObject("properties").putObject(property).putArray("enum");
        for (var variant : mapping.properties()) {
            values.add(variant.getKey());
            ObjectNode rule = rules.addObject();
            ObjectNode named = rule.putObject("if");
            named.putArray("required").add(property);
            named.putObject("properties").putObject(property).put("const", variant.getKey());
            rule.putObject("then").set("$ref", variant.getValue());
        }
    }

    @Override
    public Mono<ClientResponse> filter(ClientRequest request, ExchangeFunction next) {
        String path = ApiPath.relative(request.url().getRawPath());
        if (path == null) return next.exchange(request);
        PathContainer requested = PathContainer.parsePath(path);
        if (!compares(requested)) return next.exchange(request);
        return next.exchange(request).flatMap(response -> {
            if (!isJson(response.headers().contentType())) {
                return checked(request.method(), requested, response, "").thenReturn(response);
            }
            return DataBufferUtils.join(response.bodyToFlux(DataBuffer.class))
                    .map(AnswerComparison::read)
                    .defaultIfEmpty(new byte[0])
                    .flatMap(body -> checked(
                                    request.method(), requested, response, new String(body, StandardCharsets.UTF_8))
                            .thenReturn(response.mutate()
                                    .body(consumed -> Flux.just(DefaultDataBufferFactory.sharedInstance.wrap(body)))
                                    .build()));
        });
    }

    /** Whether the answers of a path relative to the API are compared. */
    boolean compares(PathContainer path) {
        return areas.stream().anyMatch(area -> area.matches(path));
    }

    private static boolean isJson(Optional<MediaType> type) {
        return type.map(MediaType::getSubtype)
                .filter(subtype -> subtype.equals("json") || subtype.endsWith("+json"))
                .isPresent();
    }

    private static byte[] read(DataBuffer buffer) {
        byte[] bytes = new byte[buffer.readableByteCount()];
        buffer.read(bytes);
        DataBufferUtils.release(buffer);
        return bytes;
    }

    private Mono<Void> checked(HttpMethod method, PathContainer path, ClientResponse response, String body) {
        Optional<Operation> operation = operations.stream()
                .filter(candidate ->
                        candidate.method().equals(method) && candidate.path().matches(path))
                .findFirst();
        int status = response.statusCode().value();
        List<String> differences;
        if (operation.isPresent()) {
            differences = differences(operation.get(), response, body);
        } else {
            // A route that does not exist, or that the caller may not know, is refused.
            differences = response.statusCode().is4xxClientError() ? List.of() : List.of("no such operation");
        }
        if (differences.isEmpty()) return Mono.empty();
        String name = operation.map(Operation::toString).orElse(method + " " + path.value());
        return Mono.error(new AssertionError("%s answered %d, which differs from server/openapi.yaml:\n  %s"
                .formatted(name, status, String.join("\n  ", differences))));
    }

    private List<String> differences(Operation operation, ClientResponse response, String body) {
        List<String> differences = new ArrayList<>();
        String declared = Integer.toString(response.statusCode().value());
        if (!operation.responses().has(declared)) {
            String range = declared.charAt(0) + "XX";
            boolean inRange = operation.responses().has(range);
            differences.add("status " + declared + " is not declared" + (inRange ? ", only " + range : ""));
            if (!inRange) return differences;
            declared = range;
        }
        JsonNode answer = operation.responses().path(declared);
        for (var header : answer.path("headers").properties()) {
            if (header.getValue().path("required").asBoolean(false)
                    && !response.headers().asHttpHeaders().containsHeader(header.getKey())) {
                differences.add("the required header " + header.getKey() + " is missing");
            }
        }
        Set<String> types = Set.copyOf(answer.path("content").propertyNames());
        Optional<MediaType> sent = response.headers().contentType();
        Optional<String> type = types.stream()
                .filter(candidate ->
                        sent.isPresent() && MediaType.parseMediaType(candidate).equalsTypeAndSubtype(sent.get()))
                .findFirst();
        if (type.isPresent()) {
            if (isJson(sent)) {
                JsonNode schema = answer.path("content").path(type.get()).path("schema");
                differences.addAll(bodyDifferences(operation + " " + declared + " " + type.get(), schema, body));
            }
        } else if (sent.isPresent() || !types.isEmpty()) {
            differences.add(
                    "the content type is " + sent.map(MediaType::toString).orElse("absent") + ", declared is "
                            + (types.isEmpty() ? "no body" : String.join(" or ", types)));
        }
        return differences;
    }

    private List<String> bodyDifferences(String key, JsonNode declared, String body) {
        try {
            return schemas
                    .computeIfAbsent(key, missing -> schema(declared))
                    .validate(JsonMapper.shared().readTree(body))
                    .stream()
                    .map(error -> "body" + error.getInstanceLocation() + ": " + error.getMessage())
                    .distinct()
                    .toList();
        } catch (JacksonException e) {
            return List.of("the body is not JSON");
        }
    }

    /** References resolve inside the schema's own document, so it carries the components. */
    private Schema schema(JsonNode declared) {
        ObjectNode root = (ObjectNode) declared.deepCopy();
        root.set("components", components);
        return registry.getSchema(root);
    }
}
