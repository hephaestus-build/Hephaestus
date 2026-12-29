package de.tum.cit.aet.hephaestus.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.source.tree.LiteralTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.util.JavacTask;
import com.sun.source.util.TreePath;
import com.sun.source.util.TreePathScanner;
import com.sun.source.util.Trees;
import com.tngtech.archunit.core.domain.JavaClass;
import de.tum.cit.aet.hephaestus.accounts.auth.mcp.dto.McpTokenErrorDTO;
import de.tum.cit.aet.hephaestus.agentruns.gateway.WorkspaceBudgetExceededException;
import de.tum.cit.aet.hephaestus.agentruns.gateway.route.SandboxRoute;
import de.tum.cit.aet.hephaestus.platform.web.ProblemResponse;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeMirror;
import javax.tools.ToolProvider;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.yaml.snakeyaml.Yaml;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The check cannot infer fields from hand-written JSON or a new error body outside these two contracts. */
class ProblemDetailArchitectureTest extends HephaestusArchitectureTest {
    private static final Set<String> STANDARD = Set.of("type", "title", "status", "detail", "instance");

    @Test
    void shouldDescribeExactlyTheExtensionsThatPublicProblemsCarry() throws IOException {
        Object yaml = new Yaml().load(Files.readString(Path.of("..", "openapi.yaml")));
        JsonNode api = JsonMapper.shared().valueToTree(yaml);
        assertThat(classes.stream().filter(type -> type.isAssignableTo(ProblemDetail.class)))
                .as("Use ProblemDetail extension members instead of a subclass")
                .isEmpty();
        // The MCP token endpoint declares its own OAuth error body (RFC 6749 §5.2).
        JsonNode tokenError = JsonMapper.shared().valueToTree(new McpTokenErrorDTO("invalid_grant"));
        var schema = api.at("/components/schemas/McpTokenError/properties");
        assertThat(api.at("/paths/~1mcp~1oauth~1token/post/responses/400/content/application~1json/schema/$ref")
                        .asString())
                .isEqualTo("#/components/schemas/McpTokenError");
        assertThat(schema.propertyNames()).containsExactlyInAnyOrderElementsOf(tokenError.propertyNames());
        assertThat(shape(schema.path("error"))).isEqualTo("string");

        Map<String, String> published = new HashMap<>();
        api.at("/components/schemas/ProblemDetail/properties").properties().forEach(entry -> {
            if (!STANDARD.contains(entry.getKey())) published.put(entry.getKey(), shape(entry.getValue()));
        });

        var accesses = classes.stream()
                .flatMap(type -> type.getCodeUnitAccessesFromSelf().stream())
                .filter(call -> Set.of("setProperty", "setProperties", "getProperties")
                        .contains(call.getTarget().getName()))
                .filter(call -> call.getTargetOwner().isAssignableTo(ProblemDetail.class))
                .toList();
        assertThat(accesses.stream().filter(call -> call.getTarget().getName().equals("getProperties")))
                .as("Read the extensions through ProblemResponse.extensions, never through the live map")
                .singleElement()
                .satisfies(call -> {
                    assertThat(call.getOriginOwner().isEquivalentTo(ProblemResponse.class))
                            .isTrue();
                    assertThat(call.getOrigin().getName()).isEqualTo("extensions");
                });
        var writes = accesses.stream()
                .filter(call -> !call.getTarget().getName().equals("getProperties"))
                .filter(call -> !sandboxOnly(call.getOriginOwner()))
                .toList();
        var sources = writes.stream()
                .map(call -> Path.of(
                        "src/main/java",
                        call.getOriginOwner().getPackageName().replace('.', '/'),
                        call.getSourceCodeLocation().getSourceFileName()))
                .distinct()
                .toList();
        // Bytecode identifies every setter, including method references. javac resolves constants and the type
        // before conversion to Object. Only the setter expressions need attribution (Lombok does not run here).
        var compiler = ToolProvider.getSystemJavaCompiler();
        try (var files = compiler.getStandardFileManager(null, null, null)) {
            var task = (JavacTask) compiler.getTask(
                    null,
                    files,
                    diagnostic -> {},
                    List.of("-proc:none"),
                    null,
                    files.getJavaFileObjectsFromPaths(sources));
            var units = task.parse();
            task.analyze();
            var scanner = new Writes(Trees.instance(task));
            units.forEach(unit -> scanner.scan(unit, null));
            assertThat(scanner.count)
                    .as("Use direct ProblemDetail setters with constant keys: %s", writes)
                    .isEqualTo(writes.size());
            assertThat(published).containsExactlyInAnyOrderEntriesOf(scanner.members);
        }
    }

    // AgentGatewayDescriptionConfiguration gives the sandbox gateway its own API description.
    private static boolean sandboxOnly(JavaClass type) {
        if (type.isAnnotatedWith(SandboxRoute.class)) return true;
        if (type.isAnnotatedWith(RestControllerAdvice.class)) {
            var advice = type.getAnnotationOfType(RestControllerAdvice.class);
            return List.of(advice.annotations()).equals(List.of(SandboxRoute.class));
        }
        // The gateway's budget exception supplies data for a refused attempt, outside the public HTTP responses.
        return type.isEquivalentTo(WorkspaceBudgetExceededException.class);
    }

    private static final class Writes extends TreePathScanner<@Nullable Void, @Nullable Void> {
        private final Trees trees;
        private final Map<String, String> members = new HashMap<>();
        private int count;

        Writes(Trees trees) {
            this.trees = trees;
        }

        private static boolean onProblem(Element method) {
            return method.getEnclosingElement() instanceof TypeElement owner
                    && owner.getQualifiedName().contentEquals(ProblemDetail.class.getName());
        }

        @Override
        public @Nullable Void visitMethodInvocation(MethodInvocationTree call, @Nullable Void unused) {
            var method = trees.getElement(getCurrentPath());
            if (method != null && onProblem(method)) {
                var args = call.getArguments();
                switch (method.getSimpleName().toString()) {
                    case "setProperty" -> {
                        var key = args.getFirst();
                        var element = trees.getElement(new TreePath(getCurrentPath(), key));
                        Object name = key instanceof LiteralTree literal
                                ? literal.getValue()
                                : element instanceof VariableElement variable ? variable.getConstantValue() : null;
                        if (!(name instanceof String field)) throw new AssertionError("Use a constant key: " + call);
                        String type = shape(trees.getTypeMirror(new TreePath(getCurrentPath(), args.getLast())));
                        members.merge(field, type, (first, next) -> {
                            assertThat(next).as(field).isEqualTo(first);
                            return first;
                        });
                        count++;
                    }
                    case "setProperties" -> throw new AssertionError("Use setProperty for new members: " + call);
                    default -> {}
                }
            }
            return super.visitMethodInvocation(call, null);
        }
    }

    private static String shape(TypeMirror type) {
        if (type instanceof DeclaredType declared) {
            if (declared.asElement().getKind() == ElementKind.ENUM) return "string";
            var args = declared.getTypeArguments();
            return switch (declared.asElement().toString()) {
                case "java.lang.String" -> "string";
                case "java.lang.Long" -> "integer:int64";
                case "java.lang.Integer" -> "integer:int32";
                case "java.util.UUID" -> "string:uuid";
                case "java.time.Instant" -> "string:date-time";
                case "java.util.List" -> "array:" + shape(args.getFirst());
                case "java.util.Map" -> "object:" + shape(args.getLast());
                default ->
                    "#/components/schemas/"
                            + declared.asElement().getSimpleName().toString().replaceFirst("DTO$", "");
            };
        }
        return switch (type.getKind()) {
            case LONG -> "integer:int64";
            case INT -> "integer:int32";
            default -> throw new AssertionError("Unknown problem member type: " + type);
        };
    }

    private static String shape(JsonNode schema) {
        if (schema.has("$ref")) return schema.path("$ref").asString();
        String type = schema.path("type").asString();
        return switch (type) {
            case "array" -> "array:" + shape(schema.path("items"));
            case "object" -> "object:" + shape(schema.path("additionalProperties"));
            default -> schema.has("format") ? type + ":" + schema.path("format").asString() : type;
        };
    }
}
