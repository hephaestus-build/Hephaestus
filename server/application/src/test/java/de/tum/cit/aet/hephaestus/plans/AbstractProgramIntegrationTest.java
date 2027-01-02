package de.tum.cit.aet.hephaestus.plans;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * A workspace with one admin and three members, and the routes of its programs. It speaks HTTP and JSON, as a client
 * does, and names no type of the module.
 */
public abstract class AbstractProgramIntegrationTest extends AbstractWorkspaceIntegrationTest {
    private static final JsonMapper JSON = new JsonMapper();

    /** Two steps and a moment three days before each, written as the server writes them. */
    protected static final JsonNode PROGRAM = json("""
            {
              "name": "First release",
              "purpose": "Ship a first version that others can try.",
              "startsOn": "2027-01-04",
              "endsOn": "2027-02-14",
              "timeZone": "Europe/Berlin",
              "steps": [
                {"key": "merged", "name": "First change merged", "dueOn": "2027-01-15"},
                {"key": "release", "name": "Release others can try", "dueOn": "2027-02-05"}
              ],
              "moments": [
                {
                  "type": "AROUND_STEP", "key": "before-merged", "step": "merged", "days": -3, "time": "09:00:00",
                  "help": "Find the smallest next step."
                },
                {
                  "type": "AROUND_STEP", "key": "before-release", "step": "release", "days": -3, "time": "09:00:00",
                  "help": "Find the smallest next step."
                }
              ]
            }
            """);

    protected static final JsonNode OTHER = named("Second release");

    @Autowired
    protected WebTestClient client;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    protected JdbcTemplate jdbc;

    @Autowired
    protected TransactionTemplate transactions;

    @Autowired
    protected OwnerScope owners;

    @Autowired
    private List<PersonDataCatalog> catalogs;

    /** Reads past row-level security, which hides the rows of a program from an unbound role. */
    protected final JdbcTemplate owner = PostgreSQLTestContainer.ownerJdbc();

    protected Workspace course;
    protected long workspace;
    protected long admin;
    protected long ada;
    protected long bo;
    protected long cy;

    @BeforeEach
    void setUpCourse() {
        course = workspace("course");
        workspace = id(course);
        admin = member(course, "Ina Instructor", WorkspaceRole.ADMIN);
        ada = member(course, "Ada Lovelace", WorkspaceRole.MEMBER);
        bo = member(course, "Bo Hidden", WorkspaceRole.MEMBER);
        cy = member(course, "Cy Curious", WorkspaceRole.MEMBER);
    }

    protected static JsonNode json(String text) {
        return JSON.readTree(text);
    }

    protected static JsonNode named(String name) {
        return with(PROGRAM, "name", name);
    }

    /** The same JSON with another text in one field. */
    protected static JsonNode with(JsonNode node, String field, String text) {
        var copy = (ObjectNode) node.deepCopy();
        copy.put(field, text);
        return copy;
    }

    /** The program with these steps and without a moment. */
    protected static JsonNode withSteps(JsonNode... steps) {
        var copy = (ObjectNode) PROGRAM.deepCopy();
        copy.putArray("steps").addAll(List.of(steps));
        copy.putArray("moments");
        return copy;
    }

    /** A step of the program as it is, by its place. */
    protected static JsonNode stepOfProgram(int place) {
        return PROGRAM.path("steps").path(place);
    }

    protected JsonNode create(JsonNode draft) {
        return create(course, admin, draft);
    }

    protected JsonNode create(Workspace in, long account, JsonNode draft) {
        return body(ask(HttpMethod.POST, account, in, "/admin/plans/programs", Map.of("draft", draft))
                .expectStatus()
                .isCreated());
    }

    protected JsonNode published() {
        return ok(publish(create(PROGRAM)));
    }

    protected JsonNode get(JsonNode program) {
        return ok(ask(HttpMethod.GET, admin, at(program, ""), null));
    }

    protected WebTestClient.ResponseSpec save(JsonNode program, JsonNode draft) {
        return ask(HttpMethod.PUT, admin, at(program, "/draft"), Map.of("revision", revision(program), "draft", draft));
    }

    protected WebTestClient.ResponseSpec publish(JsonNode program) {
        return status(program, "PUBLISHED");
    }

    protected WebTestClient.ResponseSpec status(JsonNode program, String status) {
        return status(course, admin, program, status);
    }

    protected WebTestClient.ResponseSpec status(Workspace in, long account, JsonNode program, String status) {
        return ask(
                HttpMethod.PATCH,
                account,
                in,
                at(program, "/status"),
                Map.of("revision", revision(program), "status", status));
    }

    protected WebTestClient.ResponseSpec audience(JsonNode program, String audience, long... accounts) {
        return ask(
                HttpMethod.PUT,
                admin,
                at(program, "/audience"),
                Map.of(
                        "revision",
                        revision(program),
                        "audience",
                        audience,
                        "accountIds",
                        Arrays.stream(accounts).mapToObj(Long::toString).toList()));
    }

    protected WebTestClient.ResponseSpec contact(JsonNode program, long account) {
        return contact(course, admin, program, account);
    }

    protected WebTestClient.ResponseSpec contact(Workspace in, long as, JsonNode program, long account) {
        return ask(
                HttpMethod.PUT,
                as,
                in,
                at(program, "/contact"),
                Map.of("revision", revision(program), "accountId", Long.toString(account)));
    }

    protected WebTestClient.ResponseSpec delete(JsonNode program) {
        return ask(HttpMethod.DELETE, admin, at(program, "?revision=" + revision(program)), null);
    }

    /** The programs that the person sees, with their own dates. */
    protected List<JsonNode> own(long account) {
        return elements(ok(ask(HttpMethod.GET, account, "/plans/programs", null)));
    }

    /** The steps of the first program that the person sees. */
    protected List<JsonNode> ownSteps(long account) {
        return elements(own(account).getFirst().path("ownSteps"));
    }

    protected WebTestClient.ResponseSpec change(long account, UUID program, String step, String status, int daysLater) {
        return change(account, program, step, status, false, daysLater);
    }

    protected WebTestClient.ResponseSpec change(
            long account, UUID program, String step, String status, boolean leftOut, int daysLater) {
        return change(course, account, program, step, status, leftOut, daysLater);
    }

    protected WebTestClient.ResponseSpec change(
            Workspace in, long account, UUID program, String step, String status, boolean leftOut, int daysLater) {
        return ask(
                HttpMethod.PUT,
                account,
                in,
                "/plans/programs/" + program + "/steps/" + step,
                Map.of("status", status, "leftOut", leftOut, "daysLater", daysLater));
    }

    /** The steps that the person changed, in every workspace. */
    protected List<@Nullable String> ownRows(long account) {
        return owner.queryForList("SELECT step_key FROM plan_step WHERE account_id = ?", String.class, account);
    }

    protected static UUID id(JsonNode program) {
        return UUID.fromString(program.path("id").asString());
    }

    protected static long revision(JsonNode program) {
        return program.path("revision").longValue();
    }

    protected static String at(JsonNode program, String below) {
        return "/admin/plans/programs/" + id(program) + below;
    }

    protected WebTestClient.ResponseSpec ask(HttpMethod method, long account, String path, @Nullable Object body) {
        return ask(method, account, course, path, body);
    }

    protected WebTestClient.ResponseSpec ask(
            HttpMethod method, long account, Workspace in, String path, @Nullable Object body) {
        var request = client.method(method)
                .uri("/workspaces/" + in.getWorkspaceSlug() + path)
                .headers(headers -> headers.setBearerAuth("mock-jwt-member-" + account));
        return send(request, body);
    }

    protected static WebTestClient.ResponseSpec send(WebTestClient.RequestBodySpec request, @Nullable Object body) {
        return body == null
                ? request.exchange()
                : request.contentType(MediaType.APPLICATION_JSON)
                        .bodyValue(body)
                        .exchange();
    }

    protected static JsonNode ok(WebTestClient.ResponseSpec response) {
        return body(response.expectStatus().isOk());
    }

    private static JsonNode body(WebTestClient.ResponseSpec response) {
        return Objects.requireNonNull(
                response.expectBody(JsonNode.class).returnResult().getResponseBody());
    }

    protected static int statusOf(WebTestClient.ResponseSpec response) {
        return response.expectBody(Void.class).returnResult().getStatus().value();
    }

    /** The parts of the problem that could tell one refusal from another; its instance names the requested path. */
    protected static Map<String, Object> problem(WebTestClient.ResponseSpec response, int status) {
        var body = Objects.requireNonNull(response.expectStatus()
                .isEqualTo(status)
                .expectBody(new ParameterizedTypeReference<LinkedHashMap<String, Object>>() {})
                .returnResult()
                .getResponseBody());
        body.keySet().retainAll(List.of("type", "title", "status", "detail"));
        return body;
    }

    protected static List<JsonNode> elements(JsonNode array) {
        assertThat(array.isArray()).isTrue();
        return array.valueStream().toList();
    }

    protected Workspace workspace(String name) {
        return workspaces.save(WorkspaceTestFixtures.activeWorkspace(
                name + "-" + UUID.randomUUID().toString().substring(0, 8)));
    }

    protected long member(Workspace in, String name, WorkspaceRole role) {
        long account = id(persistAccount(name));
        workspaceMembershipService.createMembership(in, account, role);
        return account;
    }

    protected static long id(Account account) {
        return Objects.requireNonNull(account.getId());
    }

    protected static long id(Workspace workspace) {
        return Objects.requireNonNull(workspace.getId());
    }

    protected PersonDataContributor store(String name) {
        return catalogs.stream()
                .flatMap(catalog -> catalog.contributors().stream())
                .filter(store -> store.store().equals(name))
                .findFirst()
                .orElseThrow();
    }

    protected <T> T asOwner(long account, Supplier<T> work) {
        return Objects.requireNonNull(transactions.execute(status -> {
            owners.ofJob(account);
            return work.get();
        }));
    }
}
