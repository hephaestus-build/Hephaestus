package de.tum.cit.aet.hephaestus.work.integration.submission;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.core.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.core.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.core.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.core.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.connections.integration.core.connection.IdentityProvider;
import de.tum.cit.aet.hephaestus.connections.integration.core.connection.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.core.exception.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.integration.core.connection.IdentityProviderType;
import de.tum.cit.aet.hephaestus.testconfig.AccountFixtures;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.TeamSubmissions;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.TeamSubmissions.CaptureRoute;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.TeamSubmissions.Draft;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.TeamSubmissions.Sender;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.TeamSubmissions.Submitted;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.MembershipService;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.project.TeamProjectService;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Who may read a submitted version as it was captured, and what an ended or withheld one still says. */
class TeamVersionContentIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private WebTestClient client;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private JsonMapper mapper;

    @Autowired
    private TeamSubmissions submissions;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private MembershipService memberships;

    @Autowired
    private TeamProjectService teamProjects;

    @Autowired
    private TeamVersionHistory history;

    @Autowired
    private IdentityRepository identities;

    @Autowired
    private IdentityProviderRepository providers;

    private Workspace course;
    private Workspace otherCourse;
    private long student;
    private long classmate;
    private UUID team;
    private Submitted first;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        course = workspace("course");
        otherCourse = workspace("other-course");
        student = member(course, WorkspaceRole.MEMBER);
        classmate = member(course, WorkspaceRole.MEMBER);
        team = team(course, student, classmate);
        first = submit(null, "figma-v1.json");
    }

    @Test
    void shouldReadAVersionAsItWasCapturedAlsoAfterANewerOne() {
        var second = submit(first.itemId(), "figma-v2.json");

        var read = version(classmate, first.versionId());

        assertThat(read.path("version").path("number").asInt()).isOne();
        assertThat(read.path("version").path("title").asString()).isEqualTo("Cup return");
        assertThat(read.path("version").path("available").asBoolean()).isTrue();
        assertThat(read.path("snapshots")).hasSize(1);
        var snapshot = read.path("snapshots").get(0);
        assertThat(snapshot.path("document").asString()).isEqualTo(document("figma-v1.json"));
        // A citation names an element by this pair, so the answer must give each element under both stored ids.
        assertThat(snapshot.path("elements")
                        .valueStream()
                        .map(element -> Map.of(
                                "snapshot_id",
                                        UUID.fromString(
                                                snapshot.path("snapshotId").asString()),
                                "element_id", element.path("elementId").asString(),
                                "kind", element.path("kind").asString(),
                                "label", element.path("label").asString(),
                                "text", element.path("text").asString()))
                        .toList())
                .isNotEmpty()
                .isEqualTo(jdbc.queryForList(
                        "SELECT e.snapshot_id, e.element_id, e.kind, e.label, e.text FROM team_element e"
                                + " JOIN team_snapshot s ON s.id = e.snapshot_id"
                                + " WHERE s.workspace_id = ? AND s.version_id = ? ORDER BY e.first_line",
                        id(course),
                        first.versionId()));
        assertThat(snapshot.path("leftOut"))
                .as("what the plugin could not take from the board")
                .isEqualTo(mapper.readTree("""
                        [{"code": "HIDDEN", "count": 1}, {"code": "NOT_CAPTURED", "count": 1}]
                        """));
        assertThat(version(student, second.versionId())
                        .path("snapshots")
                        .get(0)
                        .path("document")
                        .asString())
                .isEqualTo(document("figma-v2.json"));
    }

    /** The answer differs in nothing that tells how the version ended, or that a restriction withholds it. */
    @ParameterizedTest
    @ValueSource(
            strings = {
                "withdrawn",
                "expired",
                "past its expiry date",
                "item removed",
                "submitter in deletion",
                "submitter's identity erased",
            })
    void shouldServeNoContentOfAVersionThatIsNotAvailable(String end) {
        switch (end) {
            case "withdrawn", "expired" ->
                jdbc.update(
                        "UPDATE team_item_version SET state = ?, title = NULL WHERE id = ?",
                        end.toUpperCase(Locale.ROOT),
                        first.versionId());
            case "past its expiry date" ->
                jdbc.update(
                        "UPDATE team_item_version SET expires_at = now() - interval '1 minute' WHERE id = ?",
                        first.versionId());
            case "item removed" -> jdbc.update("UPDATE team_item SET removed_at = now() WHERE id = ?", first.itemId());
            case "submitter in deletion" -> jdbc.update("UPDATE account SET status = 'DELETING' WHERE id = ?", student);
            case "submitter's identity erased" -> eraseIdentity(student);
            default -> throw new IllegalArgumentException(end);
        }

        var read = version(classmate, first.versionId());

        assertThat(read.path("version").path("available").asBoolean()).isFalse();
        assertThat(read.path("version").propertyNames())
                .containsExactlyInAnyOrder("versionId", "itemId", "number", "submittedAt", "available");
        assertThat(read.path("snapshots")).isEmpty();
    }

    /** A restriction covers the work, not one submission: the reviews of a later version are withheld with it. */
    @Test
    void shouldWithholdALaterVersionByAnotherMemberOfTheSameWork() {
        var second = submit(first.itemId(), "figma-v2.json", classmate);
        assertThat(version(classmate, second.versionId()).path("snapshots")).hasSize(1);

        jdbc.update("UPDATE account SET status = 'DELETING' WHERE id = ?", student);

        var read = version(classmate, second.versionId());
        assertThat(read.path("version").path("available").asBoolean()).isFalse();
        assertThat(read.path("snapshots")).isEmpty();
    }

    /** A suspension that commits after the filter has admitted the request must still refuse the read. */
    @Test
    void shouldRefuseTheReadWhenTheWorkspaceIsSuspendedAfterTheRequestWasAdmitted() {
        jdbc.update("UPDATE workspace SET status = 'SUSPENDED' WHERE id = ?", id(course));

        assertThatThrownBy(() -> history.read(id(course), team, first.versionId(), student))
                .isInstanceOf(EntityNotFoundException.class);
    }

    @Test
    void shouldRefuseASignedOutClient() {
        client.get()
                .uri(
                        "/workspaces/{slug}/team-projects/{team}/versions/{version}",
                        course.getWorkspaceSlug(),
                        team,
                        first.versionId())
                .exchange()
                .expectStatus()
                .isUnauthorized();
    }

    /** Each of these reads the same, so a guessed id tells nothing. */
    @ParameterizedTest
    @ValueSource(
            strings = {
                "member outside the team",
                "workspace admin outside the team",
                "member of another team",
                "former member",
                "blocked account",
                "team mentor off",
                "removed team",
                "version of another team",
                "another workspace",
            })
    void shouldAnswerAsForAnUnknownVersionWhenTheCallerMayNotReadIt(String refusal) {
        UUID unknownVersion = UUID.randomUUID();
        var unknown = notFound(get(course, student, team, unknownVersion), unknownVersion);
        long caller = student;
        UUID path = team;
        Workspace workspace = course;
        switch (refusal) {
            case "member outside the team" -> caller = member(course, WorkspaceRole.MEMBER);
            case "blocked account" -> jdbc.update("UPDATE account SET status = 'BLOCKED' WHERE id = ?", student);
            case "removed team" -> jdbc.update("UPDATE project_team SET removed_at = now() WHERE id = ?", team);
            case "workspace admin outside the team" -> caller = member(course, WorkspaceRole.ADMIN);
            case "member of another team" -> {
                caller = member(course, WorkspaceRole.MEMBER);
                team(course, caller);
            }
            case "former member" -> {
                teamProjects.leave(id(course), team, classmate);
                caller = classmate;
            }
            case "team mentor off" ->
                jdbc.update("UPDATE workspace SET team_mentor_enabled = false WHERE id = ?", id(course));
            // The caller is in both teams, and the version is not of the team in the address.
            case "version of another team" -> path = team(course, student);
            case "another workspace" -> {
                memberships.createMembership(otherCourse, student, WorkspaceRole.MEMBER);
                path = team(otherCourse, student);
                workspace = otherCourse;
            }
            default -> throw new IllegalArgumentException(refusal);
        }

        assertThat(notFound(get(workspace, caller, path, first.versionId()), first.versionId()))
                .isEqualTo(unknown);
    }

    private WebTestClient.ResponseSpec get(Workspace workspace, long account, UUID teamId, UUID versionId) {
        return client.get()
                .uri(
                        "/workspaces/{slug}/team-projects/{team}/versions/{version}",
                        workspace.getWorkspaceSlug(),
                        teamId,
                        versionId)
                .headers(headers -> headers.setBearerAuth("mock-jwt-member-" + account))
                .exchange();
    }

    private JsonNode version(long account, UUID versionId) {
        return mapper.readTree(Objects.requireNonNull(get(course, account, team, versionId)
                .expectStatus()
                .isOk()
                .expectBody(String.class)
                .returnResult()
                .getResponseBody()));
    }

    /** The 404 body without the asked id, which must not differ between an unknown version and a refused one. */
    private static String notFound(WebTestClient.ResponseSpec response, UUID asked) {
        return Objects.requireNonNull(response.expectStatus()
                        .isNotFound()
                        .expectBody(String.class)
                        .returnResult()
                        .getResponseBody())
                .replaceAll("\"(instance|requestId)\":\"[^\"]*\"", "")
                .replace(asked.toString(), "");
    }

    private void eraseIdentity(long account) {
        var provider = providers
                .findByTypeAndServerUrl(IdentityProviderType.GITHUB, "https://github.com")
                .orElseGet(
                        () -> providers.save(new IdentityProvider(IdentityProviderType.GITHUB, "https://github.com")));
        var identity = new Identity();
        identity.setAccount(accounts.findById(account).orElseThrow());
        identity.setProviderId(Objects.requireNonNull(provider.getId()));
        identity.setProviderUserKey("S" + UUID.randomUUID().toString().substring(0, 8));
        identity.setTeamKey("");
        identities.save(identity);
        databaseTestUtils.erase(Objects.requireNonNull(provider.getId()), identity.getProviderUserKey(), "");
    }

    private Submitted submit(@Nullable Long item, String fixture) {
        return submit(item, fixture, student);
    }

    private Submitted submit(@Nullable Long item, String fixture, long account) {
        return submissions.submit(
                new Sender(id(course), team, account),
                CaptureRoute.PLUGIN_CAPTURE,
                new Draft(
                        item,
                        new ItemKind("team.board"),
                        "figma-selection/1",
                        document(fixture).getBytes(StandardCharsets.UTF_8),
                        "Cup return",
                        null,
                        null),
                UUID.randomUUID());
    }

    private static String document(String fixture) {
        try {
            return new ClassPathResource("team-review/" + fixture).getContentAsString(StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private Workspace workspace(String name) {
        var workspace = workspaces.save(WorkspaceTestFixtures.activeWorkspace(
                name + "-" + UUID.randomUUID().toString().substring(0, 8)));
        jdbc.update("UPDATE workspace SET team_mentor_enabled = true WHERE id = ?", workspace.getId());
        return workspace;
    }

    private long member(Workspace workspace, WorkspaceRole role) {
        long account =
                Objects.requireNonNull(accounts.save(AccountFixtures.withStatus("Student", Account.Status.ACTIVE))
                        .getId());
        memberships.createMembership(workspace, account, role);
        return account;
    }

    private UUID team(Workspace workspace, long... accountIds) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO project_team(id, workspace_id, name, created_at) VALUES (?, ?, 'Cups', now())",
                id,
                id(workspace));
        for (long account : accountIds)
            jdbc.update(
                    "INSERT INTO project_team_member(id, workspace_id, team_id, account_id, joined_at)"
                            + " VALUES (gen_random_uuid(), ?, ?, ?, now())",
                    id(workspace),
                    id,
                    account);
        return id;
    }

    private static long id(Workspace workspace) {
        return Objects.requireNonNull(workspace.getId());
    }
}
