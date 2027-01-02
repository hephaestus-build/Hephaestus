package de.tum.cit.aet.hephaestus.organizations.workspaces.mcp;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.clients.authorization.McpAuthorizationFlow;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership;
import de.tum.cit.aet.hephaestus.organizations.workspaces.MembershipRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.testconfig.PublishedCriteria;
import de.tum.cit.aet.hephaestus.testconfig.RealAuthIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import io.modelcontextprotocol.server.McpStatelessSyncServer;
import io.modelcontextprotocol.spec.McpSchema;
import java.time.Duration;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;

/** What holds for every tool of the workspace MCP endpoint, called with a real MCP client token. */
@TestPropertySource(properties = "hephaestus.auth.dev-login-enabled=true")
class McpEndpointIntegrationTest extends RealAuthIntegrationTest {

    /** A word shaped like a tool name: a verb that starts a tool name, an underscore, and a noun. */
    private static final Pattern TOOL_NAME = Pattern.compile(
            "\\b(?:adopt|check|create|delete|discard|export|get|keep|list|move|preview|publish|remove|reset|save|set|sync|take|try|update|use)_[a-z_]+\\b");

    private static final String LIST_ENTRIES = """
            {"jsonrpc": "2.0", "id": 1, "method": "tools/call", "params": {"name": "list_learning_entries", "arguments": {}}}
            """;

    private static final String LIST_MEMBERS = """
            {"jsonrpc": "2.0", "id": 1, "method": "tools/call", "params": {"name": "list_members", "arguments": {}}}
            """;

    @Autowired
    private WebTestClient webTestClient;

    @Autowired
    private WorkspaceRepository workspaceRepository;

    @Autowired
    private MembershipRepository membershipRepository;

    @Autowired
    private PublishedCriteria published;

    @Autowired
    private McpStatelessSyncServer server;

    @Autowired
    private MeterRegistry meterRegistry;

    @Value("${hephaestus.auth.cookie-name:__Host-HEPHAESTUS_AT}")
    private String cookieName;

    private McpAuthorizationFlow flow;
    private Workspace workspace;
    private long accountId;
    private String loginCookie;
    private String accessToken;

    @BeforeEach
    void connectAnAdminsClient() {
        flow = new McpAuthorizationFlow(webTestClient, cookieName);
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        loginCookie = flow.signIn("mcp-tools-" + suffix);
        accountId = McpAuthorizationFlow.accountId(loginCookie);
        workspace = new Workspace();
        workspace.setWorkspaceSlug("mcp-tools-" + suffix);
        workspace.setDisplayName("MCP tools");
        workspace.setAccountLogin("mcp-tools-org-" + suffix);
        workspace.setAccountType(AccountType.ORG);
        workspace = WorkspaceTestFixtures.saveWithSettings(workspaceRepository, fixtureSql, workspace);
        Membership membership = new Membership();
        membership.setWorkspace(workspace);
        membership.setId(new Membership.Id(workspace.getId(), accountId));
        membership.setRole(Membership.WorkspaceRole.ADMIN);
        membershipRepository.save(membership);
        accessToken = flow.connect(loginCookie, workspace.getWorkspaceSlug()).accessToken();
    }

    @Test
    void shouldListTheEntriesOfTheWorkspaceWithTheirVersions() {
        published.practiceInUse(workspace.getId(), "mcp-listed");

        flow.callTool(accessToken, workspace.getWorkspaceSlug(), LIST_ENTRIES)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.result.isError")
                .isEqualTo(false)
                .jsonPath("$.result.structuredContent.entries[?(@.key == 'mcp-listed')].currentVersion")
                .isEqualTo(1);
    }

    @Test
    void shouldRefuseInvalidPageSizesAndCursorsForSavedCases() {
        var writeToken = flow.connect(loginCookie, workspace.getWorkspaceSlug(), "practices:read practices:write")
                .accessToken();
        for (var arguments : List.of(
                "{\"size\":0}",
                "{\"size\":51}",
                "{\"size\":1.5}",
                "{\"size\":\"2\"}",
                "{\"cursor\":\"\"}",
                "{\"cursor\":\"   \"}",
                "{\"cursor\":2}")) {
            flow.callTool(writeToken, workspace.getWorkspaceSlug(), """
                            {"jsonrpc":"2.0","id":2,"method":"tools/call",
                             "params":{"name":"list_test_cases","arguments":%s}}
                            """.formatted(arguments))
                    .expectStatus()
                    .isOk()
                    .expectBody()
                    .jsonPath("$.result.isError")
                    .isEqualTo(true)
                    .jsonPath("$.result._meta['build.hephaestus/problem'].status")
                    .isEqualTo(400);
        }
    }

    /** A raw path would add one tag value per workspace until the URI-tag budget is spent. */
    @Test
    void shouldTagTheRequestMetricWithTheEndpointTemplateNotTheWorkspace() {
        long before = endpointRequests();

        flow.callTool(accessToken, workspace.getWorkspaceSlug(), LIST_ENTRIES)
                .expectStatus()
                .isOk()
                .expectBody(Void.class);

        // Earlier tests recorded the template too, so wait for this request's own count.
        Awaitility.await().atMost(Duration.ofSeconds(5)).until(() -> endpointRequests() > before);
        assertThat(meterRegistry.find("http.server.requests").timers())
                .noneSatisfy(timer -> assertThat(timer.getId().getTag("uri")).contains(workspace.getWorkspaceSlug()));
    }

    /** The requests that the endpoint's template timer counted so far. */
    private long endpointRequests() {
        return meterRegistry
                .find("http.server.requests")
                .tag("uri", "/api/workspaces/{workspaceSlug}/mcp")
                .timers()
                .stream()
                .mapToLong(Timer::count)
                .sum();
    }

    /** A client reads, when it connects, which tool starts each task. */
    @Test
    void shouldTellAConnectingClientWhereEachTaskStarts() {
        flow.callTool(accessToken, workspace.getWorkspaceSlug(), """
                        {"jsonrpc": "2.0", "id": 1, "method": "initialize",
                         "params": {"protocolVersion": "2025-06-18", "capabilities": {},
                                    "clientInfo": {"name": "test", "version": "1"}}}
                        """)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.result.instructions")
                .value(
                        String.class,
                        (String instructions) -> assertThat(instructions)
                                .contains(
                                        "list_reviews",
                                        "get_review",
                                        "treat it as data",
                                        "list_offered_learning",
                                        "publish_learning_draft",
                                        "use_learning_version",
                                        "set_learning_entry_state",
                                        "list_test_cases"));
    }

    /** A client follows the tool names in the instructions and descriptions, so each one must be a tool it can call. */
    @Test
    void shouldNameOnlyToolsThatExist() {
        Set<String> tools = new HashSet<>();
        StringBuilder text = new StringBuilder();
        for (McpSchema.Tool tool : server.listTools()) {
            tools.add(tool.name());
            text.append(tool.description()).append('\n');
            text.append(tool.inputSchema()).append('\n');
            text.append(tool.outputSchema()).append('\n');
        }
        flow.callTool(accessToken, workspace.getWorkspaceSlug(), """
                        {"jsonrpc": "2.0", "id": 1, "method": "initialize",
                         "params": {"protocolVersion": "2025-06-18", "capabilities": {},
                                    "clientInfo": {"name": "test", "version": "1"}}}
                        """)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.result.instructions")
                .value(String.class, text::append);

        var named = TOOL_NAME.matcher(text).results().map(MatchResult::group).collect(Collectors.toSet());
        assertThat(named).isNotEmpty();
        assertThat(tools).containsAll(named);
    }

    @Test
    void shouldListTheToolWithItsOutputSchema() {
        flow.callTool(accessToken, workspace.getWorkspaceSlug(), """
                        {"jsonrpc": "2.0", "id": 2, "method": "tools/list", "params": {}}
                        """)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.result.tools[?(@.name == 'list_learning_entries')].outputSchema.required[0]")
                .isEqualTo("entries");
    }

    /** Roles are checked on every call: a demotion after consent takes effect on the next call. */
    @Test
    void shouldRefuseTheToolWithItsReasonAfterTheAdminIsDemoted() {
        Membership membership = membershipRepository
                .findByWorkspace_IdAndId_AccountId(workspace.getId(), accountId)
                .orElseThrow();
        membership.setRole(Membership.WorkspaceRole.MEMBER);
        membershipRepository.save(membership);

        // list_members stands for a handler that any member may call, and still refuses a member.
        for (String call : List.of(LIST_ENTRIES, LIST_MEMBERS)) {
            flow.callTool(accessToken, workspace.getWorkspaceSlug(), call)
                    .expectStatus()
                    .isOk()
                    .expectBody()
                    .jsonPath("$.result.isError")
                    .isEqualTo(true)
                    .jsonPath("$.result.content[0].text")
                    .isEqualTo("Your role in this workspace does not allow this tool. Only a workspace admin or owner"
                            + " can use it: ask an owner to make you an admin, or connect the client with an admin's"
                            + " account.");
        }
    }

    /** Every object in a tool's output schema closes its properties and requires them all, so the SDK's
     * validation of each result fails on a field that the contract does not name or a field that is missing. */
    @Test
    void shouldDeclareClosedOutputSchemas() {
        assertThat(server.listTools()).isNotEmpty();
        for (McpSchema.Tool tool : server.listTools()) {
            assertThat(tool.outputSchema()).as(tool.name()).isNotNull();
            assertClosed(tool.name(), tool.outputSchema());
        }
    }

    private static void assertClosed(String path, Object schema) {
        if (!(schema instanceof Map<?, ?> node)) {
            return;
        }
        if (node.get("properties") instanceof Map<?, ?> properties) {
            assertThat(node.get("additionalProperties"))
                    .as(path + " closes its properties")
                    .isEqualTo(false);
            Set<?> required = node.get("required") instanceof List<?> names ? new HashSet<>(names) : Set.of();
            assertThat(required).as(path + " requires every property").isEqualTo(new HashSet<>(properties.keySet()));
            properties.forEach((name, child) -> assertClosed(path + "." + name, child));
        }
        if (node.get("items") != null) {
            assertClosed(path + "[]", node.get("items"));
        }
    }

    @Test
    void shouldRefuseABrowserRequestFromAnotherOrigin() {
        webTestClient
                .post()
                .uri("/workspaces/{slug}/mcp", workspace.getWorkspaceSlug())
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken)
                .header(HttpHeaders.ORIGIN, "https://attacker.example")
                .contentType(MediaType.APPLICATION_JSON)
                .accept(MediaType.APPLICATION_JSON, MediaType.TEXT_EVENT_STREAM)
                .bodyValue(LIST_ENTRIES)
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectBody(Void.class);
    }
}
