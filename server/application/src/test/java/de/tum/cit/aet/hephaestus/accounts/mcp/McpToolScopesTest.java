package de.tum.cit.aet.hephaestus.accounts.mcp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.auth.mcp.McpCallGrant;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.modelcontextprotocol.server.McpStatelessSyncServer;
import io.modelcontextprotocol.spec.McpSchema;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.context.support.StaticApplicationContext;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.servlet.function.HandlerFunction;
import org.springframework.web.servlet.function.ServerRequest;
import org.springframework.web.servlet.function.ServerResponse;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Each scope reaches exactly the tools that name it (ADR 0110 decision 14), through the endpoint's own route, filters
 * and server. One test tool stands for each scope.
 */
@Tag("unit")
class McpToolScopesTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String DRAFT_TOOLS = "read_practices change_practices";
    private static final String PRACTICE_TOOLS = DRAFT_TOOLS + " publish_practices";
    private static final String PLAN_TOOLS = "read_plans draft_plans";

    private final List<String> calls = new ArrayList<>();
    private final List<McpTool> tools = List.of(
            new ReadPractices(calls),
            new ChangePractices(calls),
            new PublishPractices(calls),
            new ReadPlans(calls),
            new DraftPlans(calls));
    private @Nullable McpStatelessSyncServer server;

    @AfterEach
    void closeTheServer() {
        if (server != null) server.close();
    }

    @ParameterizedTest
    @CsvSource({
        "practices:read, read_practices, " + PRACTICE_TOOLS,
        "practices:write, " + DRAFT_TOOLS + ", " + PRACTICE_TOOLS,
        "practices:read practices:write, " + DRAFT_TOOLS + ", " + PRACTICE_TOOLS,
        "practices:publish, publish_practices, " + PRACTICE_TOOLS,
        "practices:write practices:publish, " + PRACTICE_TOOLS + ", " + PRACTICE_TOOLS,
        "plans:read, read_plans, " + PLAN_TOOLS,
        "plans:draft, draft_plans, " + PLAN_TOOLS,
        "plans:read plans:draft, " + PLAN_TOOLS + ", " + PLAN_TOOLS,
        "practices:read plans:draft, read_practices draft_plans, " + PRACTICE_TOOLS + " " + PLAN_TOOLS,
    })
    void shouldRunOnlyTheToolsOfTheGrantedScopes(String granted, String callable, String listed) throws Exception {
        MockMvc endpoint = endpointFor(granted);

        assertThat(post(
                                endpoint,
                                "initialize",
                                Map.of(
                                        "protocolVersion",
                                        "2025-06-18",
                                        "capabilities",
                                        Map.of(),
                                        "clientInfo",
                                        Map.of("name", "test", "version", "1")))
                        .getStatus())
                .isEqualTo(HttpStatus.OK.value());
        JsonNode list = JSON.readTree(post(endpoint, "tools/list", Map.of()).getContentAsString());
        assertThat(list.at("/result/tools")
                        .valueStream()
                        .map(tool -> tool.path("name").asString()))
                .containsExactlyInAnyOrder(listed.split(" "));

        List<String> allowed = Arrays.asList(callable.split(" "));
        for (McpTool tool : tools) {
            String name = tool.definition().name();
            calls.clear();
            var answer = post(endpoint, "tools/call", Map.of("name", name, "arguments", Map.of()));
            if (allowed.contains(name)) {
                assertThat(answer.getStatus()).as(name).isEqualTo(HttpStatus.OK.value());
                assertThat(calls).containsExactly(name);
            } else {
                assertThat(answer.getStatus()).as(name).isEqualTo(HttpStatus.FORBIDDEN.value());
                assertThat(answer.getHeader(HttpHeaders.WWW_AUTHENTICATE))
                        .isEqualTo(
                                new McpToolScopes(tools).of(name).orElseThrow().value());
                assertThat(calls).isEmpty();
            }
        }
    }

    @Test
    void shouldOfferOnlyTheScopesThatAToolNeeds() {
        assertThat(new McpToolScopes(List.of(tools.get(1), tools.get(0))).offered())
                .containsExactly(McpScope.PRACTICES_READ, McpScope.PRACTICES_WRITE);
        assertThat(new McpToolScopes(tools).offered()).containsExactly(McpScope.values());
    }

    @Test
    void shouldRefuseToStartWithAToolThatNamesNoScope() {
        McpTool unnamed = new McpTool() {
            @Override
            public McpSchema.Tool definition() {
                return tools.getFirst().definition();
            }

            @Override
            public McpSchema.CallToolResult call(Map<String, Object> arguments) {
                return McpTools.result(Map.of());
            }
        };

        assertThatThrownBy(() -> new McpToolScopes(List.of(unnamed))).isInstanceOf(IllegalStateException.class);
    }

    private MockMvc endpointFor(String granted) {
        var configuration = new McpServerConfiguration();
        var scopes = new McpToolScopes(tools);
        var transport = configuration.mcpTransport(JSON, "https://hephaestus.example");
        var context = new StaticApplicationContext();
        context.refresh();
        server = configuration.mcpServer(
                transport, JSON, tools, scopes, context, new SimpleMeterRegistry(), (workspaceId, grantId) -> {});
        var guard = new GrantOf(McpScope.withIncluded(McpScope.parse(granted)));
        return MockMvcBuilders.routerFunctions(configuration.mcpRoutes(transport, guard, scopes, JSON))
                .build();
    }

    private static MockHttpServletResponse post(MockMvc endpoint, String method, Map<String, Object> params)
            throws Exception {
        return endpoint.perform(MockMvcRequestBuilders.post("/api/workspaces/lab/mcp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .accept(MediaType.APPLICATION_JSON, MediaType.TEXT_EVENT_STREAM)
                        .content(JSON.writeValueAsString(
                                Map.of("jsonrpc", "2.0", "id", 1, "method", method, "params", params))))
                .andReturn()
                .getResponse();
    }

    /** A guard whose grant is active, so that only the scopes decide. */
    private record GrantOf(Set<McpScope> scopes) implements McpRequestGuard {
        @Override
        public ServerResponse filter(ServerRequest request, HandlerFunction<ServerResponse> next) throws Exception {
            request.attributes().put(McpCallGrant.ATTRIBUTE, new McpCallGrant(1L, UUID.randomUUID(), scopes, null));
            return next.handle(request);
        }

        @Override
        public ServerResponse insufficientScope(String slug, McpScope needed) {
            return ServerResponse.status(HttpStatus.FORBIDDEN)
                    .header(HttpHeaders.WWW_AUTHENTICATE, needed.value())
                    .build();
        }
    }

    private interface RecordingTool extends McpTool {
        List<String> calls();

        String name();

        @Override
        default McpSchema.Tool definition() {
            return McpTools.readTool(JSON, name(), name(), name(), McpTools.NO_INPUT, "{\"type\": \"object\"}");
        }

        @Override
        default McpSchema.CallToolResult call(Map<String, Object> arguments) {
            calls().add(name());
            return McpTools.result(Map.of());
        }
    }

    @McpToolFor(controller = Object.class, method = "none", scope = McpScope.PRACTICES_READ)
    private record ReadPractices(List<String> calls) implements RecordingTool {
        @Override
        public String name() {
            return "read_practices";
        }
    }

    @McpToolFor(controller = Object.class, method = "none", scope = McpScope.PRACTICES_WRITE)
    private record ChangePractices(List<String> calls) implements RecordingTool {
        @Override
        public String name() {
            return "change_practices";
        }
    }

    @McpToolFor(controller = Object.class, method = "none", scope = McpScope.PRACTICES_PUBLISH)
    private record PublishPractices(List<String> calls) implements RecordingTool {
        @Override
        public String name() {
            return "publish_practices";
        }
    }

    @McpToolFor(controller = Object.class, method = "none", scope = McpScope.PLANS_READ)
    private record ReadPlans(List<String> calls) implements RecordingTool {
        @Override
        public String name() {
            return "read_plans";
        }
    }

    @McpToolFor(controller = Object.class, method = "none", scope = McpScope.PLANS_DRAFT)
    private record DraftPlans(List<String> calls) implements RecordingTool {
        @Override
        public String name() {
            return "draft_plans";
        }
    }
}
