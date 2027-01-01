package de.tum.cit.aet.hephaestus.context.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.identities.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.oauth.OAuthStateService;
import de.tum.cit.aet.hephaestus.context.connections.connection.oauth.StartedSetupDTO;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.platform.security.SystemSecrets;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.AuditedRequestCheck;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.web.util.UriComponentsBuilder;

class StartedSetupIntegrationTest extends OfferedToolsIntegrationTest {
    @Autowired
    private SystemSecrets secrets;

    @Autowired
    private WebTestClient client;

    @Autowired
    private IdentityRepository identities;

    @Autowired
    private OAuthStateService states;

    private Workspace workspace;
    private long owner;
    private long admin;
    private long member;

    @BeforeEach
    void setUp() {
        workspace = workspace();
        owner = ownerOf(workspace);
        admin = join(workspace, Membership.WorkspaceRole.ADMIN);
        member = join(workspace, Membership.WorkspaceRole.MEMBER);
    }

    @Test
    void shouldContinueTheSetupOfAnotherAdminAndRefuseItsOldAddress() {
        String old = start(owner);
        var listed = open(workspace, owner);
        assertThat(listed).singleElement().satisfies(setup -> {
            assertThat(setup.tool()).isEqualTo("slack");
            assertThat(setup.startedByMe()).isTrue();
            assertThat(setup.expiresAt()).isAfter(setup.startedAt());
            assertThat(Arrays.asList(old.split("\\|"))).doesNotContain(setup.id());
        });
        var seenByAdmin = open(workspace, admin).getFirst();
        assertThat(seenByAdmin.id()).isEqualTo(listed.getFirst().id());
        assertThat(seenByAdmin.startedByMe()).isFalse();

        String renewed = continued(seenByAdmin.id(), admin);

        assertThatThrownBy(() -> states.consume(old)).isInstanceOf(IllegalArgumentException.class);
        assertThat(open(workspace, admin)).singleElement().satisfies(setup -> {
            assertThat(setup.id()).isNotEqualTo(seenByAdmin.id());
            assertThat(setup.startedByMe()).isTrue();
        });
        request(HttpMethod.POST, workspace, seenByAdmin.id() + "/continue", admin, HttpStatus.NOT_FOUND);
        assertThat(states.consume(renewed).actorAccountId()).isEqualTo(admin);
    }

    @Test
    void shouldForgetADiscardedSetupWithTheEarlierOnesOfThePerson() {
        String earlier = start(owner);
        String newest = start(owner);
        String id = open(workspace, admin).getFirst().id();

        request(HttpMethod.DELETE, workspace, id, admin, HttpStatus.NO_CONTENT);

        assertThat(open(workspace, admin)).isEmpty();
        for (String state : List.of(earlier, newest)) {
            assertThatThrownBy(() -> states.consume(state)).isInstanceOf(IllegalArgumentException.class);
        }
        request(HttpMethod.DELETE, workspace, id, admin, HttpStatus.NOT_FOUND);
    }

    @Test
    void shouldNotOfferASetupThatCameToAnEnd() {
        start(owner);
        String finished = start(admin);
        String id = open(workspace, admin).getFirst().id();

        states.consume(finished);

        assertThat(open(workspace, admin)).isEmpty();
        request(HttpMethod.POST, workspace, id + "/continue", admin, HttpStatus.NOT_FOUND);
        request(HttpMethod.DELETE, workspace, id, admin, HttpStatus.NOT_FOUND);
    }

    @Test
    void shouldContinueASetupOnceWhenTwoAdminsAskTogether() {
        start(owner);
        String id = open(workspace, owner).getFirst().id();

        var answers = List.of(owner, admin).stream()
                .map(caller -> CompletableFuture.supplyAsync(OrganizationJobs.captureSupplier(() -> client.post()
                        .uri("/workspaces/{slug}/connections/setups/{id}/continue", workspace.getWorkspaceSlug(), id)
                        .headers(headers -> headers.setBearerAuth("mock-jwt-member-" + caller))
                        .exchange()
                        .expectBody(Void.class)
                        .returnResult()
                        .getStatus()
                        .value())))
                .toList();

        assertThat(answers.stream().map(CompletableFuture::join)).containsExactlyInAnyOrder(200, 404);
        assertThat(open(workspace, owner)).hasSize(1);
    }

    @Test
    void shouldKeepASetupFromMembersAndFromOtherWorkspaces() {
        String state = start(owner);
        String id = open(workspace, owner).getFirst().id();
        Workspace other = workspace();
        long stranger = ownerOf(other);

        request(HttpMethod.GET, workspace, "", member, HttpStatus.FORBIDDEN);
        request(HttpMethod.POST, workspace, id + "/continue", member, HttpStatus.FORBIDDEN);
        request(HttpMethod.DELETE, workspace, id, member, HttpStatus.FORBIDDEN);
        assertThat(open(other, stranger)).isEmpty();
        request(HttpMethod.POST, other, id + "/continue", stranger, HttpStatus.NOT_FOUND);
        request(HttpMethod.DELETE, other, id, stranger, HttpStatus.NOT_FOUND);

        assertThat(states.consume(state).workspaceId()).isEqualTo(workspace.getId());
    }

    private Workspace workspace() {
        String name = "setup-" + UUID.randomUUID();
        var creator = persistUser(name);
        // Only a person who has signed in holds the role of an admin.
        TestUserFactory.ensureAccountForUser(fixtureSql, accountRepository, identities, creator);
        var created = createWorkspace(name, "Setups", name, AccountType.ORG, creator);
        WorkFixtures.slackApp(created.getId()).signWith(secrets, "test");
        return created;
    }

    private long join(Workspace joined, Membership.WorkspaceRole role) {
        long account = Objects.requireNonNull(persistAccount(role.name()).getId());
        workspaceMembershipService.createMembership(joined, account, role);
        return account;
    }

    private String start(long account) {
        String state = stateOf(client.post()
                .uri("/workspaces/{slug}/connections", workspace.getWorkspaceSlug())
                .headers(headers -> headers.setBearerAuth("mock-jwt-member-" + account))
                .bodyValue(Map.of("kind", "SLACK"))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(CreateConnectionResultDTO.class)
                .returnResult()
                .getResponseBody());
        // The answer is only the page of the provider. Its completion is recorded with the connection.
        AuditedRequestCheck.acceptUnchanged(ConnectionController.class, "createConnection");
        return state;
    }

    private String continued(String id, long account) {
        return stateOf(client.post()
                .uri("/workspaces/{slug}/connections/setups/{id}/continue", workspace.getWorkspaceSlug(), id)
                .headers(headers -> headers.setBearerAuth("mock-jwt-member-" + account))
                .exchange()
                .expectStatus()
                .isOk()
                .expectHeader()
                .exists("Set-Cookie")
                .expectBody(CreateConnectionResultDTO.class)
                .returnResult()
                .getResponseBody());
    }

    private static String stateOf(@Nullable CreateConnectionResultDTO answer) {
        var url = Objects.requireNonNull(Objects.requireNonNull(answer).nextAction())
                .url();
        return URLDecoder.decode(
                Objects.requireNonNull(UriComponentsBuilder.fromUri(url)
                        .build()
                        .getQueryParams()
                        .getFirst("state")),
                StandardCharsets.UTF_8);
    }

    private List<StartedSetupDTO> open(Workspace of, long account) {
        return Objects.requireNonNull(client.get()
                .uri("/workspaces/{slug}/connections/setups", of.getWorkspaceSlug())
                .headers(headers -> headers.setBearerAuth("mock-jwt-member-" + account))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBodyList(StartedSetupDTO.class)
                .returnResult()
                .getResponseBody());
    }

    private void request(HttpMethod method, Workspace of, String path, long account, HttpStatus status) {
        client.method(method)
                .uri("/workspaces/" + of.getWorkspaceSlug() + "/connections/setups"
                        + (path.isEmpty() ? "" : "/" + path))
                .headers(headers -> headers.setBearerAuth("mock-jwt-member-" + account))
                .exchange()
                .expectStatus()
                .isEqualTo(status)
                .expectBody(Void.class);
    }
}
