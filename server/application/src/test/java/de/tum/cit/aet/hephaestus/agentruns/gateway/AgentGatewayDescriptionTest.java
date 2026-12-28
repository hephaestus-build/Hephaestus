package de.tum.cit.aet.hephaestus.agentruns.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.agentruns.gateway.route.SandboxRoute;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;
import org.springframework.core.MethodIntrospector;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.web.bind.annotation.RequestMapping;
import org.yaml.snakeyaml.Yaml;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Holds {@code server/agent-gateway.yaml} to the controllers without the generation. {@code AgentGatewayErrorsScopeTest}
 * proves that every controller of a sandbox path carries {@link SandboxRoute}, which this test selects by.
 */
class AgentGatewayDescriptionTest extends BaseUnitTest {

    @Test
    void shouldDescribeEverySandboxRouteOfTheCodeAndNoOtherRoute() throws IOException {
        assertThat(described().keySet())
                .as("run `vp run generate:api` after a change of a sandbox route")
                .containsExactlyInAnyOrderElementsOf(mapped().keySet());
    }

    @Test
    void shouldAskForTheRunHeadersOnEveryRouteThatTakesASandboxRun() throws IOException {
        var described = described();
        mapped().forEach((route, handler) -> {
            if (!Arrays.asList(handler.getParameterTypes()).contains(SandboxRun.class)) return;
            assertThat(Objects.requireNonNull(described.get(route))
                            .path("parameters")
                            .valueStream()
                            .filter(parameter -> parameter.path("required").asBoolean())
                            .map(parameter -> parameter.path("name").asString()))
                    .as(route)
                    .contains("runId", SandboxRunArgumentResolver.RUN_HEADER, SandboxRunArgumentResolver.EPOCH_HEADER);
        });
    }

    /** Each operation of the file by its method and path. */
    private static Map<String, JsonNode> described() throws IOException {
        Object yaml = new Yaml().load(Files.readString(Path.of("..", "agent-gateway.yaml")));
        var operations = new TreeMap<String, JsonNode>();
        for (var path : new JsonMapper().valueToTree(yaml).path("paths").properties())
            for (var operation : path.getValue().properties())
                operations.put(operation.getKey().toUpperCase(Locale.ROOT) + " " + path.getKey(), operation.getValue());
        return operations;
    }

    /** Each handler of the application's sandbox controllers by its method and path; the stubs of other tests are out. */
    private static Map<String, Method> mapped() {
        var routes = new TreeMap<String, Method>();
        for (Class<?> controller : AgentGatewayDescriptionConfiguration.controllers()) {
            if (!origin(controller).equals(origin(AgentRunController.class))) continue;
            String prefix = Objects.requireNonNull(
                            AnnotatedElementUtils.findMergedAnnotation(controller, RequestMapping.class))
                    .path()[0];
            MethodIntrospector.selectMethods(controller, (MethodIntrospector.MetadataLookup<RequestMapping>)
                            method -> AnnotatedElementUtils.findMergedAnnotation(method, RequestMapping.class))
                    .forEach((handler, mapping) -> {
                        for (var verb : mapping.method())
                            for (String path : mapping.path().length == 0 ? List.of("") : List.of(mapping.path()))
                                routes.put(verb + " " + prefix + path, handler);
                    });
        }
        return routes;
    }

    private static String origin(Class<?> type) {
        return type.getProtectionDomain().getCodeSource().getLocation().toExternalForm();
    }
}
