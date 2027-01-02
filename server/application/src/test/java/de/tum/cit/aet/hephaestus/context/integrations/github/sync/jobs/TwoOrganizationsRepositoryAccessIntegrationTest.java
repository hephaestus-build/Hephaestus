package de.tum.cit.aet.hephaestus.context.integrations.github.sync.jobs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.TokenConnections;
import de.tum.cit.aet.hephaestus.context.connections.integrations.SyncExecutionHandle;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.connection.GitHubPatConfig;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.credential.GitHubAppTokenService;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.installation.InstallationRepositoryListing.InstallationRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.sync.webhooks.ingress.GitHubSubjectKeyDeriver;
import de.tum.cit.aet.hephaestus.context.sync.SyncJobType;
import de.tum.cit.aet.hephaestus.context.sync.inbox.ProviderEventConsumer;
import de.tum.cit.aet.hephaestus.context.sync.inbox.ProviderEventReceiver;
import de.tum.cit.aet.hephaestus.context.sync.inbox.ProviderEventReceiver.Reception.Stored;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationContext;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.ScriptedGitHub;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures.Place;
import de.tum.cit.aet.hephaestus.testconfig.StubInstallationRepositoryListing;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.testconfig.UnboundEntryPoint;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.BeanFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.reactive.server.WebTestClient;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Two organizations read one repository of GitHub, each through its own connection. When GitHub narrows who can read the
 * repository, each organization narrows by its own event or by its own sync, and the other one changes nothing in it.
 * The same people are in both organizations, with the same accounts on GitHub.
 */
class TwoOrganizationsRepositoryAccessIntegrationTest extends AbstractWorkspaceIntegrationTest {

    private static final String FIXTURE_ORG_LOGIN = "HephaestusTest";
    private static final long OWNER_ID = 215361191L;
    private static final long INSTALLATION = 42L;
    private static final String NAME = "TestRepository";
    private static final String REPOSITORY = FIXTURE_ORG_LOGIN + "/" + NAME;
    private static final long REPOSITORY_ID = 998279771L;

    /** An installation that lists nothing counts as not read, so this repository always stays in it. */
    private static final String OTHER = "SecondRepository";

    private static final long OTHER_ID = 1023535697L;

    private static final String STAYS = "stays";
    /** The person whom the recorded event of a removed collaborator names. */
    private static final String LEAVES = "hephaestususer";
    /** A member of both workspaces whom GitHub never lists, so only a public repository is open to this person. */
    private static final String UNLISTED = "unlisted";

    private static final Map<String, Long> PEOPLE = Map.of(STAYS, 501L, LEAVES, 231938035L, UNLISTED, 503L);

    /** What GitHub changes, and who can open the work before it, after the event alone, and after the next sync. */
    private enum Narrowing {
        PRIVATIZED("repository.privatized", "PUBLIC", Set.of(STAYS, LEAVES, UNLISTED), Set.of(), Set.of(STAYS, LEAVES)),
        COLLABORATOR_REMOVED("member.removed", "PRIVATE", Set.of(STAYS, LEAVES), Set.of(STAYS), Set.of(STAYS));

        private final String payload;
        private final String visibility;
        private final Set<String> before;
        private final Set<String> afterEvent;
        private final Set<String> afterSync;

        Narrowing(
                String payload, String visibility, Set<String> before, Set<String> afterEvent, Set<String> afterSync) {
            this.payload = payload;
            this.visibility = visibility;
            this.before = before;
            this.afterEvent = afterEvent;
            this.afterSync = afterSync;
        }

        String event() {
            return payload.substring(0, payload.indexOf('.'));
        }
    }

    /** @param accounts the account of each person in this organization, by login */
    private record Course(
            OrganizationContext organization,
            Workspace workspace,
            long connection,
            Map<String, Long> accounts,
            long item) {}

    @MockitoSpyBean
    private GitHubAppTokenService appTokens;

    @Autowired
    private StubInstallationRepositoryListing installation;

    @Autowired
    private ScriptedGitHub gitHub;

    @Autowired
    private GitHubScopeSync sync;

    @Autowired
    private ProviderEventReceiver receiver;

    @Autowired
    private ProviderEventConsumer consumer;

    @Autowired
    private GitHubSubjectKeyDeriver deriver;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private BeanFactory beans;

    @Autowired
    private WebTestClient http;

    @Autowired
    private ObjectMapper mapper;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate rows;

    @BeforeEach
    void gitHubHasTheInstallation() {
        doReturn("installation-token").when(appTokens).installationToken(eq(INSTALLATION), any());
        gitHub.account(OWNER_ID, FIXTURE_ORG_LOGIN);
        gitHub.hosts(FIXTURE_ORG_LOGIN + "/" + OTHER, OTHER_ID, "PRIVATE", Map.of());
        installationReads(true);
    }

    @AfterEach
    void forgetTheInstallation() {
        installation.reset();
    }

    @UnboundEntryPoint
    @ParameterizedTest
    @EnumSource
    void shouldNarrowEachOrganizationByItsOwnEvent(Narrowing change) throws IOException {
        gitHubBefore(change);
        var a = course(fixtureSql.first(), null);
        var b = course(second(), null);
        assertThat(readers(a, b)).isEqualTo(change.before);
        assertThat(readers(b, a)).isEqualTo(change.before);

        gitHubAfter(change);
        var payload = delivered(change.payload);
        if (change == Narrowing.PRIVATIZED)
            ((ObjectNode) payload.path("repository"))
                    .put("id", REPOSITORY_ID)
                    .put("name", NAME)
                    .put("full_name", REPOSITORY);
        receive(change.event(), payload, 2);

        handle(a);
        assertThat(readers(a, b)).isEqualTo(change.afterEvent);
        assertThat(readers(b, a)).isEqualTo(change.before);

        handle(b);
        assertThat(readers(a, b)).isEqualTo(change.afterEvent);
        assertThat(readers(b, a)).isEqualTo(change.afterEvent);

        syncLater(b);
        assertThat(readers(a, b)).isEqualTo(change.afterEvent);
        assertThat(readers(b, a)).isEqualTo(change.afterSync);
    }

    @UnboundEntryPoint
    @ParameterizedTest
    @EnumSource
    void shouldNarrowEachOrganizationByItsOwnSyncWhenTheEventIsLost(Narrowing change) {
        gitHubBefore(change);
        var a = course(fixtureSql.first(), null);
        var b = course(second(), null);
        assertThat(readers(a, b)).isEqualTo(change.before);
        assertThat(readers(b, a)).isEqualTo(change.before);

        gitHubAfter(change);

        syncLater(a);
        assertThat(readers(a, b)).isEqualTo(change.afterSync);
        assertThat(readers(b, a)).isEqualTo(change.before);

        // No sync of this organization ran for longer than a proof counts.
        age(b, Duration.ofHours(49));
        assertThat(readers(a, b)).isEqualTo(change.afterSync);
        assertThat(readers(b, a)).isEmpty();

        syncLater(b);
        assertThat(readers(a, b)).isEqualTo(change.afterSync);
        assertThat(readers(b, a)).isEqualTo(change.afterSync);
    }

    /** Organizations that share an installation lose a repository of it together, so the second one reads by a token. */
    @UnboundEntryPoint
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldCloseTheWorkOnlyWhereTheInstallationLosesTheRepository(boolean eventArrives) throws IOException {
        gitHub.hosts(REPOSITORY, REPOSITORY_ID, "PRIVATE", people(STAYS, LEAVES));
        var a = course(fixtureSql.first(), null);
        var b = course(second(), "token-b-" + eventArrives);
        assertThat(readers(a, b)).containsExactlyInAnyOrder(STAYS, LEAVES);
        assertThat(readers(b, a)).containsExactlyInAnyOrder(STAYS, LEAVES);

        installationReads(false);
        if (eventArrives) {
            var payload = delivered("installation_repositories.removed");
            ((ArrayNode) payload.path("repositories_removed")).remove(1);
            receive("installation_repositories", payload, 1);
            handle(a);
        } else {
            syncLater(a);
        }
        assertThat(readers(a, b)).isEmpty();
        assertThat(readers(b, a)).containsExactlyInAnyOrder(STAYS, LEAVES);

        syncLater(a);
        syncLater(b);
        assertThat(readers(a, b)).isEmpty();
        assertThat(readers(b, a)).containsExactlyInAnyOrder(STAYS, LEAVES);
    }

    /** GitHub sends no event when the account of a token loses a repository. */
    @UnboundEntryPoint
    @Test
    void shouldCloseTheWorkOnlyWhereTheTokenLosesTheRepository() {
        gitHub.hosts(REPOSITORY, REPOSITORY_ID, "PRIVATE", people(STAYS, LEAVES));
        var a = course(fixtureSql.first(), "token-a-lost");
        var b = course(second(), "token-b-kept");
        assertThat(readers(a, b)).containsExactlyInAnyOrder(STAYS, LEAVES);
        assertThat(readers(b, a)).containsExactlyInAnyOrder(STAYS, LEAVES);

        gitHub.hides(REPOSITORY, "token-a-lost");
        syncLater(a);
        assertThat(readers(a, b)).isEmpty();
        assertThat(readers(b, a)).containsExactlyInAnyOrder(STAYS, LEAVES);

        syncLater(b);
        assertThat(readers(b, a)).containsExactlyInAnyOrder(STAYS, LEAVES);
    }

    private void gitHubBefore(Narrowing change) {
        gitHub.hosts(REPOSITORY, REPOSITORY_ID, change.visibility, people(STAYS, LEAVES));
    }

    /** Each change ends in a private repository. Only the removal of a collaborator changes the list of people. */
    private void gitHubAfter(Narrowing change) {
        gitHub.hosts(
                REPOSITORY,
                REPOSITORY_ID,
                "PRIVATE",
                change == Narrowing.PRIVATIZED ? people(STAYS, LEAVES) : people(STAYS));
    }

    private static Map<Long, String> people(String... logins) {
        var people = new TreeMap<Long, String>();
        for (String login : logins) people.put(Objects.requireNonNull(PEOPLE.get(login)), login);
        return people;
    }

    private void installationReads(boolean theRepository) {
        var other = new InstallationRepository(OTHER_ID, FIXTURE_ORG_LOGIN + "/" + OTHER, OTHER, true);
        installation.returns(
                theRepository
                        ? List.of(new InstallationRepository(REPOSITORY_ID, REPOSITORY, NAME, true), other)
                        : List.of(other));
    }

    private OrganizationContext second() {
        String host = "second.example.test";
        long id = Objects.requireNonNull(PostgreSQLTestContainer.ownerJdbc()
                .queryForObject(
                        "INSERT INTO organization(host,name) VALUES (?,'Course') RETURNING id", Long.class, host));
        return new OrganizationContext(id, host, false);
    }

    /** A workspace after its first sync, with one issue. It reads GitHub by the installation, or else by this token. */
    private Course course(OrganizationContext organization, @Nullable String token) {
        return organization.bind().call(() -> {
            var provider = ensureGitHubProvider();
            long server = Objects.requireNonNull(provider.getId());
            var workspace = createWorkspace(
                    "course", "Course", FIXTURE_ORG_LOGIN, AccountType.ORG, persistUserWithAccount("owner"));
            var accounts = new TreeMap<String, Long>();
            PEOPLE.forEach((login, id) -> {
                var person = TestUserFactory.ensureUser(fixtureSql, userRepository, login, id, provider);
                TestUserFactory.ensureAccountForUser(fixtureSql, accountRepository, fixtureIdentities, person);
                ensureMembership(workspace, person, WorkspaceRole.MEMBER);
                accounts.put(login, accountId(person));
            });
            String url = "https://github.com/" + REPOSITORY;
            if (token == null) {
                WorkspaceTestFixtures.connectGitHubApp(connections, workspace, INSTALLATION);
            } else {
                long connection = TokenConnections.connect(
                        beans, workspace.getId(), new GitHubPatConfig(null, OWNER_ID), FIXTURE_ORG_LOGIN, token);
                var place = new Place(true, 0, server, REPOSITORY_ID, REPOSITORY, url);
                StoredWorkFixtures.connect(rows, workspace.getId(), connection, place);
            }
            long connection = WorkspaceTestFixtures.sourceId(workspace.getId());
            OrganizationJobs.workspace(workspace.getId())
                    .run(() -> sync.syncNewConnection(workspace.getId(), mock(SyncExecutionHandle.class)));
            long repository = Objects.requireNonNull(rows.queryForObject(
                    "SELECT id FROM github.repository WHERE server_id=? AND native_id=?",
                    Long.class,
                    server,
                    REPOSITORY_ID));
            var place = new Place(true, repository, server, REPOSITORY_ID, REPOSITORY, url);
            var issue = StoredWorkFixtures.work(rows, place, false, 1, "Restore the route", "The page is missing.");
            long item = issue.select(workspace.getId(), connection).itemId();
            return new Course(organization, workspace, connection, accounts, item);
        });
    }

    private ObjectNode delivered(String name) throws IOException {
        var payload = (ObjectNode)
                mapper.readTree(new ClassPathResource("integrations/github/" + name + ".json").getContentAsByteArray());
        ((ObjectNode) payload.path("installation")).put("id", INSTALLATION);
        return payload;
    }

    private void receive(String event, ObjectNode payload, int organizations) {
        assertThat(receiver.receive(
                        IntegrationKind.GITHUB,
                        deriver.read(payload, Map.of("X-GitHub-Event", event)),
                        UUID.randomUUID().toString(),
                        mapper.writeValueAsBytes(payload)))
                .isEqualTo(new Stored(organizations));
    }

    /** The claimer of one organization takes its one event. The consumer finds the workspace, as in production. */
    private void handle(Course course) {
        course.organization().bind().run(() -> {
            assertThat(consumer.claimAndHandle()).isTrue();
            assertThat(rows.queryForList(
                            "SELECT state FROM provider_event WHERE workspace_id=?",
                            String.class,
                            course.workspace().getId()))
                    .containsExactly("DONE");
        });
    }

    private void syncLater(Course course) {
        age(course, Duration.ofHours(1));
        long workspace = course.workspace().getId();
        course.organization()
                .bind()
                .run(() -> OrganizationJobs.workspace(workspace)
                        .run(() -> sync.syncWorkspaceNow(
                                workspace, mock(SyncExecutionHandle.class), SyncJobType.RECONCILIATION)));
    }

    /** Lets this time pass for what the organization knows about its repositories. */
    private void age(Course course, Duration time) {
        long workspace = course.workspace().getId();
        double seconds = time.toSeconds();
        course.organization().bind().run(() -> {
            rows.update("""
                    UPDATE github.connected_repository SET
                        collaborators_synced_at = collaborators_synced_at - passed.time,
                        readers_synced_at = readers_synced_at - passed.time,
                        repository_visibility_confirmed_at = repository_visibility_confirmed_at - passed.time,
                        public_observation_at = public_observation_at - passed.time
                    FROM (SELECT make_interval(secs => ?) AS time) passed WHERE workspace_id = ?
                    """, seconds, workspace);
            rows.update("""
                    UPDATE github.repository r SET readers_listed_at = readers_listed_at - make_interval(secs => ?)
                    FROM github.connected_repository m
                    WHERE m.workspace_id = ? AND r.server_id = m.server_id AND r.native_id = m.native_id
                    """, seconds, workspace);
        });
    }

    /** The people who can open the work of their organization. Nobody can open the work of the other one there. */
    private Set<String> readers(Course course, Course other) {
        var readers = new TreeSet<String>();
        course.accounts().forEach((login, account) -> {
            if (opens(course, account, course.item())) readers.add(login);
            assertThat(opens(course, account, other.item())).isFalse();
        });
        return readers;
    }

    private boolean opens(Course course, long account, long item) {
        int status = http.get()
                .uri(
                        "/workspaces/{workspaceSlug}/work/items/{item}",
                        course.workspace().getWorkspaceSlug(),
                        item)
                .header(HttpHeaders.HOST, course.organization().host())
                .headers(headers -> headers.setBearerAuth("mock-jwt-member-" + account))
                .exchange()
                .expectBody(Void.class)
                .returnResult()
                .getStatus()
                .value();
        assertThat(status).isIn(200, 404);
        return status == 200;
    }
}
