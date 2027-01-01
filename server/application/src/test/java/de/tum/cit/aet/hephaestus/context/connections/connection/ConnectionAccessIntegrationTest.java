package de.tum.cit.aet.hephaestus.context.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.platform.web.ApiPath;
import de.tum.cit.aet.hephaestus.testconfig.TestAuthUtils;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.core.io.buffer.DataBufferUtils;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/**
 * Who may call each operation that sets up, reads or cleans up a connection. The table holds every operation of
 * {@link #PACKAGES}, so a new one there fails here until it names its role.
 */
@TestPropertySource(properties = "hephaestus.integration.outline.enabled=true")
class ConnectionAccessIntegrationTest extends AbstractWorkspaceIntegrationTest {

    private static final String WORKSPACE = "/workspaces/{workspaceSlug}";
    private static final String CONNECTION = WORKSPACE + "/connections/{connectionId}";
    private static final String UNKNOWN_ID = "00000000-0000-4000-8000-000000000000";
    private static final String RELEASE = "{\"confirmedGone\": true, \"identityHash\": \"" + "a".repeat(64) + "\"}";

    /** No integration has this kind, so an admin gets a refusal and no app is registered. */
    private static final String UNSUPPORTED_APP = """
            {"kind": "NONE", "serverUrl": "https://example.org", "clientId": "client", "clientSecret": "secret"}""";

    /** An operation and a body that its validation accepts, because validation answers before authorization. */
    private record Operation(
            HttpMethod method,
            String path,
            String query,
            @Nullable String body) {
        String name() {
            return method + " " + path;
        }
    }

    private static Operation read(String path) {
        return new Operation(HttpMethod.GET, path, "", null);
    }

    private static Operation write(HttpMethod method, String path, @Nullable String body) {
        return new Operation(method, path, "", body);
    }

    private static final List<Operation> WORKSPACE_ADMIN = List.of(
            read(WORKSPACE + "/connections"),
            write(HttpMethod.POST, WORKSPACE + "/connections", "{\"kind\": \"GITHUB\"}"),
            read(WORKSPACE + "/connections/{id}"),
            write(HttpMethod.DELETE, WORKSPACE + "/connections/{id}", null),
            read(WORKSPACE + "/connections/catalog"),
            read(CONNECTION + "/check"),
            read(CONNECTION + "/actions"),
            write(HttpMethod.PUT, CONNECTION + "/actions", "{\"allowed\":[\"REPLY\"]}"),
            read(WORKSPACE + "/connections/setups"),
            write(HttpMethod.POST, WORKSPACE + "/connections/setups/{setupId}/continue", null),
            write(HttpMethod.DELETE, WORKSPACE + "/connections/setups/{setupId}", null),
            read(WORKSPACE + "/connections/{id}/reviews"),
            write(HttpMethod.PUT, WORKSPACE + "/connections/{id}/reviews", "{\"enabled\":true}"),
            new Operation(HttpMethod.GET, CONNECTION + "/figma/check", "?scope=file:abc", null),
            read(CONNECTION + "/figma/selections"),
            write(
                    HttpMethod.POST,
                    CONNECTION + "/figma/selections",
                    "{\"scope\":\"file:abc\",\"workspaceVisible\":true}"),
            write(HttpMethod.DELETE, CONNECTION + "/figma/selections/{selection}", null),
            read(CONNECTION + "/members"),
            write(HttpMethod.PATCH, CONNECTION + "/members", "{\"enabled\": true}"),
            write(HttpMethod.PUT, CONNECTION + "/token", "{\"token\": \"not-a-token\"}"),
            read(CONNECTION + "/sync"),
            read(CONNECTION + "/sync/resources"),
            read(CONNECTION + "/sync/jobs"),
            write(HttpMethod.POST, CONNECTION + "/sync/jobs", "{\"type\": \"RECONCILIATION\"}"),
            write(HttpMethod.PATCH, CONNECTION + "/sync/jobs/{jobId}", "{\"cancelRequested\": true}"),
            read(CONNECTION + "/provider-resource-cleanup"),
            read(WORKSPACE + "/notices"),
            read(WORKSPACE + "/integration-apps"),
            write(
                    HttpMethod.POST,
                    WORKSPACE + "/integration-apps",
                    "{\"kind\": \"NONE\", \"serverUrl\": \"https://example.org\", \"clientId\": \"1\", \"clientSecret\": \"1\"}"),
            write(HttpMethod.PATCH, WORKSPACE + "/integration-apps/{id}", "{\"version\": 0}"),
            read(CONNECTION + "/unconfirmed-actions"),
            write(HttpMethod.POST, CONNECTION + "/unconfirmed-actions/{actionId}/checks", null),
            read(WORKSPACE + "/failed-events"),
            write(HttpMethod.PUT, WORKSPACE + "/failed-events/{id}/closure", "{\"reason\": \"OUTDATED\"}"),
            write(HttpMethod.DELETE, WORKSPACE + "/failed-events/{id}/closure", null),
            write(HttpMethod.POST, WORKSPACE + "/failed-events/{id}/replays", null),
            write(HttpMethod.PATCH, WORKSPACE + "/work/github/teams/{id}", "{\"hidden\": true}"),
            write(HttpMethod.PATCH, WORKSPACE + "/work/gitlab/groups/{id}", "{\"hidden\": true}"),
            read(CONNECTION + "/repositories"),
            new Operation(HttpMethod.GET, CONNECTION + "/repositories/available", "?q=owner/name", null),
            write(
                    HttpMethod.POST,
                    CONNECTION + "/repositories",
                    "{\"repositories\": [{\"nativeId\": \"1\", \"name\": \"owner/name\"}]}"),
            read(CONNECTION + "/repositories/{nativeId}"),
            write(HttpMethod.PATCH, CONNECTION + "/repositories/{nativeId}", "{\"acting\": true}"),
            new Operation(HttpMethod.DELETE, CONNECTION + "/repositories/{nativeId}", "?version=1", null),
            read(CONNECTION + "/projects"),
            write(HttpMethod.PATCH, CONNECTION + "/projects", "{\"newProjects\": true}"),
            read(CONNECTION + "/projects/available"),
            write(
                    HttpMethod.POST,
                    CONNECTION + "/projects",
                    "{\"projects\": [{\"nativeId\": \"1\", \"path\": \"group/project\"}]}"),
            read(CONNECTION + "/projects/{nativeId}"),
            write(HttpMethod.PATCH, CONNECTION + "/projects/{nativeId}", "{\"paused\": true}"),
            new Operation(HttpMethod.DELETE, CONNECTION + "/projects/{nativeId}", "?version=1", null),
            read(CONNECTION + "/collections"),
            read(CONNECTION + "/collections/available"),
            write(HttpMethod.POST, CONNECTION + "/collections", "{\"collections\": [{\"nativeId\": \"collection\"}]}"),
            read(CONNECTION + "/collections/{nativeId}"),
            write(HttpMethod.PATCH, CONNECTION + "/collections/{nativeId}", "{\"paused\": true}"),
            new Operation(HttpMethod.DELETE, CONNECTION + "/collections/{nativeId}", "?version=1", null),
            read(CONNECTION + "/channels"),
            read(CONNECTION + "/channels/available"),
            write(HttpMethod.POST, CONNECTION + "/channels", "{\"channels\": [{\"nativeId\": \"C012345678\"}]}"),
            read(CONNECTION + "/channels/readers-notice"),
            write(HttpMethod.POST, CONNECTION + "/channels/readers-notice", "{\"nativeIds\": [\"C012345678\"]}"),
            read(CONNECTION + "/channels/{nativeId}"),
            write(HttpMethod.PATCH, CONNECTION + "/channels/{nativeId}", "{\"consent\": \"paused\"}"),
            new Operation(HttpMethod.DELETE, CONNECTION + "/channels/{nativeId}", "?version=1", null),
            read(CONNECTION + "/channels/{nativeId}/consent-events"),
            read(CONNECTION + "/opt-outs"),
            read(WORKSPACE + "/integration-apps"),
            write(HttpMethod.POST, WORKSPACE + "/integration-apps", UNSUPPORTED_APP),
            write(HttpMethod.PATCH, WORKSPACE + "/integration-apps/{id}", "{\"version\": 0, \"enabled\": false}"),
            write(HttpMethod.DELETE, WORKSPACE + "/integration-apps/{id}", null));

    private static final List<Operation> INSTANCE_ADMIN = List.of(
            write(HttpMethod.POST, CONNECTION + "/provider-resource-cleanup/{cleanupId}/release", RELEASE),
            read("/admin/settings/public-address"),
            write(HttpMethod.PUT, "/admin/settings/public-address", "{\"address\": \"https://example.org\"}"),
            write(HttpMethod.POST, "/admin/settings/public-address/hold", null),
            read("/admin/provider-resource-cleanup"),
            write(HttpMethod.POST, "/admin/provider-resource-cleanup/{cleanupId}/release", RELEASE),
            write(
                    HttpMethod.POST,
                    "/admin/person-data/erased-namespaces",
                    "{\"workspaceId\": 1, \"connectionIds\": [1]}"));

    /** Reads of a member that show only what the tool shows to that person. */
    private static final List<Operation> OWN_SIGHT = List.of(
            read(WORKSPACE + "/work/github/organizations"),
            read(WORKSPACE + "/work/github/organizations/{id}/members"),
            read(WORKSPACE + "/work/github/teams"),
            read(WORKSPACE + "/work/github/teams/{id}/members"),
            read(WORKSPACE + "/work/github/repositories"),
            read(WORKSPACE + "/work/github/repositories/{id}/access"),
            read(WORKSPACE + "/work/github/pull-requests"),
            read(WORKSPACE + "/work/github/pull-requests/{itemId}"),
            read(WORKSPACE + "/work/github/issues"),
            read(WORKSPACE + "/work/github/issues/{itemId}"),
            read(WORKSPACE + "/work/github/insights"),
            new Operation(HttpMethod.GET, WORKSPACE + "/work/github/memberships", "?person=member.1", null),
            read(WORKSPACE + "/work/gitlab/groups"),
            read(WORKSPACE + "/work/gitlab/groups/{id}/members"),
            read(WORKSPACE + "/work/gitlab/projects"),
            read(WORKSPACE + "/work/gitlab/projects/{id}/members"),
            read(WORKSPACE + "/work/gitlab/merge-requests"),
            read(WORKSPACE + "/work/gitlab/merge-requests/{itemId}"),
            read(WORKSPACE + "/work/gitlab/issues"),
            read(WORKSPACE + "/work/gitlab/issues/{itemId}"),
            read(WORKSPACE + "/work/gitlab/insights"),
            new Operation(HttpMethod.GET, WORKSPACE + "/work/gitlab/memberships", "?person=member.1", null),
            read(WORKSPACE + "/work/outline/collections/{id}/members"),
            read(WORKSPACE + "/work/outline/groups"),
            read(WORKSPACE + "/work/outline/groups/{id}/members"),
            new Operation(HttpMethod.GET, WORKSPACE + "/work/outline/memberships", "?person=member.1", null),
            read(WORKSPACE + "/work/slack/channels"),
            read(WORKSPACE + "/work/slack/channels/{channelId}/members"),
            new Operation(HttpMethod.GET, WORKSPACE + "/work/slack/memberships", "?person=member.1", null),
            read(WORKSPACE + "/work/slack/threads"),
            read(WORKSPACE + "/work/slack/threads/{itemId}"),
            read(WORKSPACE + "/work/slack/threads/{itemId}/messages"),
            read(WORKSPACE + "/work/slack/insights"),
            read(WORKSPACE + "/work/outline/groups"),
            read(WORKSPACE + "/work/outline/groups/{id}/members"),
            read(WORKSPACE + "/work/outline/collections/{id}/members"),
            new Operation(HttpMethod.GET, WORKSPACE + "/work/outline/memberships", "?person=member.1", null),
            write(HttpMethod.POST, CONNECTION + "/figma/access", null),
            write(HttpMethod.POST, CONNECTION + "/figma/access/return", "{\"state\":\"abc\",\"code\":\"abc\"}"),
            write(HttpMethod.POST, CONNECTION + "/figma/access/files", "{\"fileKey\":\"abc\"}"),
            write(HttpMethod.DELETE, CONNECTION + "/figma/access", null),
            read(WORKSPACE + "/work/figma/files"),
            read(WORKSPACE + "/work/figma/files/{itemId}"),
            read(WORKSPACE + "/work/figma/boards"),
            read(WORKSPACE + "/work/figma/boards/{itemId}"),
            read(WORKSPACE + "/work/figma/insights"));

    /** What the page for a new workspace shows before a person signs in. */
    private static final List<Operation> ANYONE = List.of(read("/tools"));

    /** The steps that a person takes before their workspace exists, and their own Slack choices. */
    private static final List<Operation> SIGNED_IN = List.of(
            read("/user/slack/preferences"),
            write(HttpMethod.POST, "/workspaces", null),
            write(HttpMethod.POST, "/workspaces/gitlab/token-validation", null),
            write(HttpMethod.POST, "/workspaces/gitlab/groups", null),
            write(HttpMethod.POST, "/workspaces/gitlab/projects", null),
            write(HttpMethod.POST, "/github-installations/{installationId}/claim", null));

    /** A member's own Slack choices, and the documents that they can read. */
    private static final List<Operation> PERSONAL = List.of(
            new Operation(
                    HttpMethod.GET,
                    WORKSPACE + "/work/outline/documents/{itemId}/comparison",
                    "?from=" + UNKNOWN_ID + "&to=00000000-0000-4000-8000-000000000001",
                    null),
            read(WORKSPACE + "/work/outline/collections"),
            read(WORKSPACE + "/work/outline/documents"),
            read(WORKSPACE + "/work/outline/insights"),
            read(WORKSPACE + "/work/outline/documents/{itemId}"),
            write(HttpMethod.PATCH, WORKSPACE + "/slack/me/preferences", null),
            write(HttpMethod.PUT, WORKSPACE + "/slack/me/direct-messages", null),
            write(HttpMethod.DELETE, WORKSPACE + "/slack/me/direct-messages", null));

    /** What a provider or its redirect calls. A signature or a one-time state protects these, not a sign-in. */
    private static final Set<String> PROVIDER = Set.of("GET /oauth/callback/{kind}", "POST /webhooks/{kind}/{*path}");

    /** Connections, the sync, and each package of a provider in the modules that use them. */
    private static final Pattern PACKAGES = Pattern.compile(
            "de\\.tum\\.cit\\.aet\\.hephaestus\\."
                    + "(context\\.(connections|sync|commands\\.action)|(\\w+\\.)+(scm|github|gitlab|slack|outline|figma))\\..*");

    @Autowired
    private WebTestClient webTestClient;

    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    private RequestMappingHandlerMapping handlerMapping;

    private String slug;
    private String memberToken;
    private String workspaceAdminToken;
    private String instanceAdminToken;

    @BeforeEach
    void setUp() {
        Workspace workspace = createWorkspace(
                "connection-access", "Connection access", "access-org", AccountType.ORG, persistUser("admin"));
        slug = workspace.getWorkspaceSlug();
        memberToken = token(workspace, "mentor", WorkspaceRole.MEMBER);
        workspaceAdminToken = token(workspace, "testuser", WorkspaceRole.ADMIN);
        instanceAdminToken = "mock-jwt-admin-"
                + Objects.requireNonNull(persistInstanceAdmin("Instance admin").getId());
    }

    private String token(Workspace workspace, String login, WorkspaceRole role) {
        var user = persistUser(login);
        ensureMembership(workspace, user, role);
        // This token carries no instance role.
        return "mock-jwt-member-" + accountId(user);
    }

    @Test
    void shouldNameARoleForEveryOperationOfAConnection() {
        var named = new ArrayList<>(PROVIDER);
        Stream.of(WORKSPACE_ADMIN, INSTANCE_ADMIN, OWN_SIGHT, ANYONE, SIGNED_IN, PERSONAL)
                .flatMap(List::stream)
                .map(Operation::name)
                .forEach(named::add);

        // A list, because a parameter or a header can tell two handlers of one path and method apart.
        assertThat(mappedOperations().map(Mapped::name)).containsExactlyInAnyOrderElementsOf(named);
    }

    @Test
    void shouldAskForASignInOnEveryOperationThatNoProviderCalls() {
        // Without this token a write stops at the CSRF check, before the sign-in check.
        var signedOut = TestAuthUtils.withCsrf(TestAuthUtils.fetchCsrfToken(webTestClient));

        // The sign-in check answers before the operation, so no operation of the specification names this status.
        webTestClient = webTestClient.mutate().filters(List::clear).build();

        assertThat(Stream.of(WORKSPACE_ADMIN, INSTANCE_ADMIN, OWN_SIGHT, SIGNED_IN, PERSONAL))
                .allSatisfy(operations ->
                        assertThat(answersOtherThan(401, signedOut, operations)).isEmpty());
    }

    @Test
    void shouldAnswerAPersonWhoIsNotSignedIn() {
        assertThat(answersOtherThan(200, headers -> {}, ANYONE)).isEmpty();
    }

    /** These act for the caller, so this test reads their rule and does not call them. */
    @Test
    void shouldAskNoAdminRoleForWhatAPersonDoesForThemselves() {
        // The creation policy of the deployment decides who creates a workspace, not a role in a workspace.
        assertThat(rulesOf(SIGNED_IN))
                .allSatisfy((name, rule) -> assertThat(rule)
                        .isEqualTo(
                                name.equals("POST /workspaces")
                                        ? "isAuthenticated() and @workspaceSecure.canCreate()"
                                        : "isAuthenticated()"));
        assertThat(rulesOf(PERSONAL))
                .isEqualTo(Map.of(
                        "GET " + WORKSPACE + "/work/outline/collections",
                        "@workspaceSecure.isMemberWithoutElevation()",
                        "GET " + WORKSPACE + "/work/outline/documents",
                        "@workspaceSecure.isMemberWithoutElevation()",
                        "GET " + WORKSPACE + "/work/outline/insights",
                        "@workspaceSecure.isMemberWithoutElevation()",
                        "GET " + WORKSPACE + "/work/outline/documents/{itemId}",
                        "@workspaceSecure.isMemberWithoutElevation()",
                        "GET " + WORKSPACE + "/work/outline/documents/{itemId}/comparison",
                        "@workspaceSecure.isMemberWithoutElevation()",
                        "PATCH " + WORKSPACE + "/slack/me/preferences",
                        "@workspaceSecure.isMember()",
                        "PUT " + WORKSPACE + "/slack/me/direct-messages",
                        "@workspaceSecure.isMemberWithoutElevation()",
                        "DELETE " + WORKSPACE + "/slack/me/direct-messages",
                        "@workspaceSecure.isMemberWithoutElevation()"));
    }

    /** For these reads, a workspace does not exist for an instance admin who is not in it. */
    @Test
    void shouldGiveTheStructureOfAToolOnlyToSomebodyInTheWorkspace() {
        assertThat(rulesOf(OWN_SIGHT).values())
                .hasSize(OWN_SIGHT.size())
                .containsOnly("@workspaceSecure.isMemberWithoutElevation()");
        assertThat(answersOtherThan(404, bearer(instanceAdminToken), OWN_SIGHT)).isEmpty();
    }

    private Map<String, String> rulesOf(List<Operation> operations) {
        var names = operations.stream().map(Operation::name).toList();
        return mappedOperations()
                .filter(mapped -> names.contains(mapped.name()))
                .collect(Collectors.toMap(Mapped::name, Mapped::rule));
    }

    /** A workspace does not exist for a person who is not in it, also when they lead another one. */
    @Test
    void shouldHideEveryOperationOfTheWorkspaceFromAnAdminOfAnotherOne() {
        Workspace other = createWorkspace(
                "connection-access-other", "Other", "other-org", AccountType.ORG, persistUser("other-admin"));
        String outsiderToken = token(other, "outsider", WorkspaceRole.ADMIN);

        // The membership check answers before the operation, as the sign-in check does.
        webTestClient = webTestClient.mutate().filters(List::clear).build();

        assertThat(Stream.of(WORKSPACE_ADMIN, OWN_SIGHT, PERSONAL))
                .allSatisfy(operations -> assertThat(answersOtherThan(404, bearer(outsiderToken), operations))
                        .isEmpty());
    }

    @Test
    void shouldRefuseEveryAdminOperationToAMember() {
        assertThat(answersOtherThan(403, bearer(memberToken), WORKSPACE_ADMIN)).isEmpty();
        assertThat(answersOtherThan(403, bearer(memberToken), INSTANCE_ADMIN)).isEmpty();
    }

    @Test
    void shouldRefuseEveryInstanceOperationToAWorkspaceAdmin() {
        assertThat(answersOtherThan(403, bearer(workspaceAdminToken), INSTANCE_ADMIN))
                .isEmpty();
    }

    /** The refusals above come from the role, so the same requests pass the role check for an admin. */
    @Test
    void shouldAdmitAWorkspaceAdminToEveryOperationOfTheWorkspace() {
        // These need no connection. Most others answer 404 or a conflict, because the workspace has none.
        assertThat(List.of("/connections", "/connections/catalog", "/failed-events"))
                .allSatisfy(path -> assertThat(status(bearer(workspaceAdminToken), read(WORKSPACE + path)))
                        .isEqualTo(200));
        assertAdmitted(workspaceAdminToken, WORKSPACE_ADMIN);
    }

    @Test
    void shouldAdmitAnInstanceAdminToEveryInstanceOperation() {
        assertThat(INSTANCE_ADMIN)
                .filteredOn(operation -> operation.method().equals(HttpMethod.GET))
                .allSatisfy(operation -> assertThat(status(bearer(instanceAdminToken), operation))
                        .isEqualTo(200));
        assertAdmitted(instanceAdminToken, INSTANCE_ADMIN);
    }

    /** What an admin acts on is missing here, and that is no failure of the server. */
    @Test
    void shouldTellAnAdminWhatIsMissing() {
        var expected = Map.of(
                "POST " + WORKSPACE + "/connections",
                400,
                "PUT " + CONNECTION + "/token",
                404,
                "POST " + CONNECTION + "/provider-resource-cleanup/{cleanupId}/release",
                404,
                "POST /admin/provider-resource-cleanup/{cleanupId}/release",
                404);

        var answers = new HashMap<String, Integer>();
        // An instance admin who is not in the workspace gets the answer of an unknown workspace.
        WORKSPACE_ADMIN.stream()
                .filter(operation -> expected.containsKey(operation.name()))
                .forEach(operation -> answers.put(operation.name(), status(bearer(workspaceAdminToken), operation)));
        INSTANCE_ADMIN.stream()
                .filter(operation -> expected.containsKey(operation.name()))
                .forEach(operation -> answers.put(operation.name(), status(bearer(instanceAdminToken), operation)));
        assertThat(answers).isEqualTo(expected);
    }

    private void assertAdmitted(String token, List<Operation> operations) {
        assertThat(operations)
                .allSatisfy(operation -> assertThat(status(bearer(token), operation))
                        .as(operation.name())
                        .isNotIn(401, 403)
                        .isLessThan(500));
    }

    private static Consumer<HttpHeaders> bearer(String token) {
        return headers -> headers.setBearerAuth(token);
    }

    private List<String> answersOtherThan(int expected, Consumer<HttpHeaders> caller, List<Operation> operations) {
        var others = new ArrayList<String>();
        for (Operation operation : operations) {
            int status = status(caller, operation);
            if (status != expected) others.add(operation.name() + " -> " + status);
        }
        return others;
    }

    private int status(Consumer<HttpHeaders> caller, Operation operation) {
        String uri = operation
                        .path()
                        .replace("{workspaceSlug}", slug)
                        .replace("{cleanupId}", UNKNOWN_ID)
                        .replace("/integration-apps/{id}", "/integration-apps/" + UNKNOWN_ID)
                        .replace("{actionId}", UNKNOWN_ID)
                        .replace("{selection}", UNKNOWN_ID)
                        .replace("/integration-apps/{id}", "/integration-apps/" + UNKNOWN_ID)
                        .replace("{slackChannelId}", "C012345678")
                        .replaceAll("\\{[^}]*}", "1")
                + operation.query();
        var request = webTestClient.method(operation.method()).uri(uri).headers(caller);
        String body = operation.body();
        var response = body == null
                ? request.exchange()
                : request.contentType(MediaType.APPLICATION_JSON)
                        .bodyValue(body)
                        .exchange();
        var answer = response.returnResult(DataBuffer.class);
        // Only the status counts, so the body is released unread.
        answer.getResponseBody().subscribe(DataBufferUtils.releaseConsumer()).dispose();
        return answer.getStatus().value();
    }

    /** An operation that Spring serves, and the authorization expression of its method or else its class. */
    private record Mapped(String name, String rule) {}

    private Stream<Mapped> mappedOperations() {
        var operations = new ArrayList<Mapped>();
        handlerMapping.getHandlerMethods().forEach((info, handler) -> {
            Class<?> controller = handler.getBeanType();
            var patterns = info.getPathPatternsCondition();
            if (patterns == null || !inScope(controller)) return;
            String rule = rule(handler);
            for (String pattern : patterns.getPatternValues()) {
                // A webhook has its own root outside the API.
                String path = Objects.requireNonNullElse(ApiPath.relative(pattern), pattern);
                var methods = info.getMethodsCondition().getMethods();
                // A mapping without a method answers every method, and no table entry can name it.
                if (methods.isEmpty()) operations.add(new Mapped("ANY " + path, rule));
                methods.forEach(method -> operations.add(new Mapped(method + " " + path, rule)));
            }
        });
        return operations.stream();
    }

    private static String rule(HandlerMethod handler) {
        var ofMethod = AnnotatedElementUtils.findMergedAnnotation(handler.getMethod(), PreAuthorize.class);
        var rule = ofMethod == null
                ? AnnotatedElementUtils.findMergedAnnotation(handler.getBeanType(), PreAuthorize.class)
                : ofMethod;
        return rule == null ? "" : rule.value();
    }

    private static boolean inScope(Class<?> controller) {
        return PACKAGES.matcher(controller.getName()).matches();
    }
}
