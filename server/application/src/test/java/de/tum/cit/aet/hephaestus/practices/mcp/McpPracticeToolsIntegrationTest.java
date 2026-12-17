package de.tum.cit.aet.hephaestus.practices.mcp;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.core.auth.mcp.McpAuthorizationFlow;
import de.tum.cit.aet.hephaestus.integration.core.spi.CandidateRefusal;
import de.tum.cit.aet.hephaestus.integration.core.spi.ItemKind;
import de.tum.cit.aet.hephaestus.practices.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.practices.PracticeVersionService;
import de.tum.cit.aet.hephaestus.practices.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewWithholdings;
import de.tum.cit.aet.hephaestus.testconfig.RealAuthIntegrationTest;
import de.tum.cit.aet.hephaestus.workspace.AccountType;
import de.tum.cit.aet.hephaestus.workspace.Membership;
import de.tum.cit.aet.hephaestus.workspace.MembershipRepository;
import de.tum.cit.aet.hephaestus.workspace.RepositorySelection;
import de.tum.cit.aet.hephaestus.workspace.Workspace;
import de.tum.cit.aet.hephaestus.workspace.WorkspaceRepository;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import io.modelcontextprotocol.server.McpStatelessSyncServer;
import io.modelcontextprotocol.spec.McpSchema;
import java.lang.reflect.Modifier;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.awaitility.Awaitility;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;

/** The practice tools of the workspace MCP endpoint, called with a real MCP client token. */
@TestPropertySource(properties = "hephaestus.auth.dev-login-enabled=true")
class McpPracticeToolsIntegrationTest extends RealAuthIntegrationTest {

    private static final String LIST_PRACTICES = """
            {"jsonrpc": "2.0", "id": 1, "method": "tools/call", "params": {"name": "list_practices", "arguments": {}}}
            """;

    private static final String EXPORT_PRACTICE = """
            {"jsonrpc": "2.0", "id": 1, "method": "tools/call", "params": {"name": "export_practice", "arguments": {"slug": "any-practice"}}}
            """;

    private static final String CHECK_PRACTICE_FILES = """
            {"jsonrpc": "2.0", "id": 1, "method": "tools/call", "params": {"name": "check_practice_files", "arguments": {"slug": "any-practice", "files": {"practice.md": "x"}}}}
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
    private PracticeVersionService versions;

    @Autowired
    private McpStatelessSyncServer server;

    @Autowired
    private MeterRegistry meterRegistry;

    @Value("${hephaestus.auth.cookie-name:__Host-HEPHAESTUS_AT}")
    private String cookieName;

    private McpAuthorizationFlow flow;
    private Workspace workspace;
    private long accountId;
    private String accessToken;

    @BeforeEach
    void connectAnAdminsClient() {
        flow = new McpAuthorizationFlow(webTestClient, cookieName);
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String cookie = flow.signIn("mcp-tools-" + suffix);
        accountId = McpAuthorizationFlow.accountId(cookie);
        workspace = new Workspace();
        workspace.setWorkspaceSlug("mcp-tools-" + suffix);
        workspace.setDisplayName("MCP tools");
        workspace.setAccountLogin("mcp-tools-org-" + suffix);
        workspace.setAccountType(AccountType.ORG);
        workspace.setRepositorySelection(RepositorySelection.ALL);
        workspace = workspaceRepository.save(workspace);
        Membership membership = new Membership();
        membership.setWorkspace(workspace);
        membership.setId(new Membership.Id(workspace.getId(), accountId));
        membership.setRole(Membership.WorkspaceRole.ADMIN);
        membershipRepository.save(membership);
        accessToken = flow.connect(cookie, workspace.getWorkspaceSlug()).accessToken();
    }

    @Test
    void shouldListTheWorkspacePracticesWithTheirVersions() {
        versions.create(new PracticeVersionService.NewPractice(
                workspace.getId(),
                "mcp-listed",
                new ItemKind("scm.pull_request"),
                DefinitionTestFixtures.definition(),
                null,
                0,
                null));

        flow.callTool(accessToken, workspace.getWorkspaceSlug(), LIST_PRACTICES)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.result.isError")
                .isEqualTo(false)
                .jsonPath("$.result.structuredContent.practices[?(@.slug == 'mcp-listed')].versionNumber")
                .isEqualTo(1);
    }

    /** A raw path would add one tag value per workspace until the URI-tag budget is spent. */
    @Test
    void shouldTagTheRequestMetricWithTheEndpointTemplateNotTheWorkspace() {
        long before = endpointRequests();

        flow.callTool(accessToken, workspace.getWorkspaceSlug(), LIST_PRACTICES)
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
                                        "list_practice_drafts",
                                        "put_practice_in_use"));
    }

    @Test
    void shouldListTheToolWithItsOutputSchema() {
        flow.callTool(accessToken, workspace.getWorkspaceSlug(), """
                        {"jsonrpc": "2.0", "id": 2, "method": "tools/list", "params": {}}
                        """)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.result.tools[?(@.name == 'list_practices')].outputSchema.required[0]")
                .isEqualTo("practices");
    }

    /**
     * A client reads from the published schema what each trial code means. The values come from the Java enums, and
     * the descriptions name each one, so a new value cannot reach a client without its meaning.
     */
    @Test
    void shouldListEveryTrialCodeWithItsMeaningWhenTheClientListsTheTrialTools() {
        var stopReasons =
                Arrays.stream(ReviewStopReason.values()).map(Enum::name).toList();
        var withheldReasons = new ArrayList<String>(stopReasons);
        Arrays.stream(CandidateRefusal.values())
                .map(refusal -> refusal.wireValue().toUpperCase(Locale.ROOT))
                .forEach(withheldReasons::add);
        withheldReasons.addAll(withholdingCodes());
        withheldReasons.add("UNKNOWN");

        for (String name : List.of("try_practice", "get_practice_trial")) {
            Map<?, ?> properties = (Map<?, ?>) Objects.requireNonNull(server.listTools().stream()
                    .filter(tool -> tool.name().equals(name))
                    .findFirst()
                    .orElseThrow()
                    .outputSchema()
                    .get("properties"));

            assertThat(values(properties, "status"))
                    .as(name)
                    .containsExactlyElementsOf(
                            Arrays.stream(ReviewStatus.values()).map(Enum::name).toList());
            assertThat(values(properties, "stopReason")).as(name).containsExactlyElementsOf(withNull(stopReasons));
            assertThat(values(properties, "withheldReason"))
                    .as(name)
                    .containsExactlyInAnyOrderElementsOf(withNull(withheldReasons));
            assertThat(values(properties, "outcome"))
                    .as(name)
                    .containsExactlyElementsOf(withNull(Arrays.stream(ResultOutcome.values())
                            .map(Enum::name)
                            .toList()));
            assertThat(description(properties, "withheldReason")).as(name).contains(withheldReasons);
            assertThat(description(properties, "status"))
                    .as(name)
                    .contains(
                            Arrays.stream(ReviewStatus.values()).map(Enum::name).toList());
            assertThat(description(properties, "outcome"))
                    .as(name)
                    .contains(Arrays.stream(ResultOutcome.values())
                            .map(Enum::name)
                            .toList());
        }
    }

    /** The withheld reasons of {@link ReviewWithholdings}; a consent that is not in place reaches staff as a role. */
    private static List<String> withholdingCodes() {
        return Arrays.stream(ReviewWithholdings.class.getFields())
                .filter(field -> Modifier.isStatic(field.getModifiers()) && field.getType() == String.class)
                .map(field -> {
                    try {
                        return ((String) field.get(null)).toUpperCase(Locale.ROOT);
                    } catch (IllegalAccessException unreadable) {
                        throw new IllegalStateException(unreadable);
                    }
                })
                .filter(code -> !code.equals(ReviewWithholdings.CONSENT_WITHHELD))
                .distinct()
                .filter(code -> Arrays.stream(ReviewStopReason.values())
                        .noneMatch(stop -> stop.name().equals(code)))
                .toList();
    }

    private static List<@Nullable Object> values(Map<?, ?> properties, String field) {
        return new ArrayList<@Nullable Object>(
                (List<?>) Objects.requireNonNull(property(properties, field).get("enum")));
    }

    private static String description(Map<?, ?> properties, String field) {
        return (String) Objects.requireNonNull(property(properties, field).get("description"));
    }

    private static Map<?, ?> property(Map<?, ?> properties, String field) {
        return (Map<?, ?>) Objects.requireNonNull(properties.get(field));
    }

    private static List<@Nullable String> withNull(List<String> codes) {
        var values = new ArrayList<@Nullable String>(codes);
        values.add(null);
        return values;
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
        for (String call : List.of(LIST_PRACTICES, LIST_MEMBERS, EXPORT_PRACTICE, CHECK_PRACTICE_FILES)) {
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
                .bodyValue(LIST_PRACTICES)
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectBody(Void.class);
    }
}
