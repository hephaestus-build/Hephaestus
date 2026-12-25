package de.tum.cit.aet.hephaestus.connections;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.jwt.HephaestusJwtIssuer;
import de.tum.cit.aet.hephaestus.accounts.auth.jwt.TokenConstraints;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountCapturedWorkExport;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountConversationExport;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountFeedbackExport;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountMentoringPlanExport;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountPersonalContextExport;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountPersonalGoalExport;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountPrivateReviewExport;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountTeamMessageExport;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.NotificationPreferencesExportQuery;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.ScmIdentityLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ConversationContextLocks;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ErasureReplyQueue;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.RestoredDisconnects;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectedRepositories;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionDataErasure;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionDataErasure.Rows;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionDataSweeper;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycle;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycle.Cause;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemAction;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemType;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionStrategies;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionSummaryDTO;
import de.tum.cit.aet.hephaestus.connections.connection.CreateConnectionResultDTO;
import de.tum.cit.aet.hephaestus.connections.connection.IntegrationCatalog;
import de.tum.cit.aet.hephaestus.connections.inbox.ProcessedEventListener;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEvent;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventConsumer;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectableTool;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionSettingsType;
import de.tum.cit.aet.hephaestus.connections.provider.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.connections.provider.DisconnectEffects.Erased;
import de.tum.cit.aet.hephaestus.connections.provider.DisconnectEffects.Kept;
import de.tum.cit.aet.hephaestus.connections.provider.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.connections.provider.github.GitHubGraphQlModel;
import de.tum.cit.aet.hephaestus.connections.provider.github.WorkspaceSetup;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.GitLabGraphQlModel;
import de.tum.cit.aet.hephaestus.platform.egress.InstanceWebhooks;
import de.tum.cit.aet.hephaestus.platform.egress.ProviderChangesQuery;
import de.tum.cit.aet.hephaestus.platform.egress.RestoreBarrierHistory;
import de.tum.cit.aet.hephaestus.platform.egress.SilentModeQuery;
import de.tum.cit.aet.hephaestus.platform.web.ApiPath;
import de.tum.cit.aet.hephaestus.testconfig.ApiWebTestClient;
import de.tum.cit.aet.hephaestus.testconfig.IsolatedTests;
import de.tum.cit.aet.hephaestus.testconfig.OwnApplication;
import de.tum.cit.aet.hephaestus.testconfig.OwnDoubles;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.TestAsyncConfiguration;
import de.tum.cit.aet.hephaestus.testconfig.Unique;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspaces.Membership;
import de.tum.cit.aet.hephaestus.workspaces.MembershipSearch;
import de.tum.cit.aet.hephaestus.workspaces.MembershipService;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.instance.OperatorStatementQuery;
import de.tum.cit.aet.hephaestus.workspaces.instance.PublicActivityPolicy;
import de.tum.cit.aet.hephaestus.workspaces.instance.PublicUsageLink;
import de.tum.cit.aet.hephaestus.workspaces.instance.WebAppRelease;
import de.tum.cit.aet.hephaestus.workspaces.project.spi.CitedTeamVersions;
import de.tum.cit.aet.hephaestus.workspaces.project.spi.TeamStandingItems;
import de.tum.cit.aet.hephaestus.workspaces.project.spi.TeamWorkReads;
import de.tum.cit.aet.hephaestus.workspaces.spi.ContentAudienceGuard;
import de.tum.cit.aet.hephaestus.workspaces.spi.MemberAiReadiness;
import de.tum.cit.aet.hephaestus.workspaces.spi.NewWorkspaceBudgets;
import de.tum.cit.aet.hephaestus.workspaces.spi.RepositoryReadersProvider;
import de.tum.cit.aet.hephaestus.workspaces.spi.ReviewRepositoryScope;
import de.tum.cit.aet.hephaestus.workspaces.spi.TeamDecisionReferences;
import de.tum.cit.aet.hephaestus.workspaces.spi.TeamReviewSetupPractices;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceAiAvailability;
import java.net.URI;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.mockito.Mockito;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.beans.factory.support.BeanDefinitionRegistry;
import org.springframework.beans.factory.support.BeanDefinitionRegistryPostProcessor;
import org.springframework.beans.factory.support.RootBeanDefinition;
import org.springframework.boot.context.TypeExcludeFilter;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.context.filter.annotation.TypeExcludeFilters;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.core.type.classreading.MetadataReader;
import org.springframework.core.type.classreading.MetadataReaderFactory;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.modulith.ApplicationModule;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.util.ClassUtils;
import reactor.core.publisher.Mono;
import tools.jackson.databind.json.JsonMapper;

/**
 * Connections starts with the modules that it declares, while no module above it exists. In that server, a tool that no
 * shared code knows connects with a pasted token, sends an event, refuses the token, asks for a wait, disconnects and
 * leaves nothing at its provider, through its own beans alone ({@link TestTool.Adapter}). Its enum value, its source
 * namespace and the database checks that name each tool are the edits that a new tool still needs outside its folder.
 *
 * <p>After the adapter is gone, connecting and receiving end, but a connection that is still stored can be read and
 * ended, because its settings stay. A database restore can bring one back at any time.
 *
 * <p>Each stand-in is a question that a module above answers in the server. The start fails when a bean needs exactly
 * one answer and there is none, and also when a module below begins to answer it itself. A bean that takes a list or an
 * optional answer starts without one, so this test does not show that question. {@code ModulithVerificationTest}
 * verifies the declarations. The test profile turns background work off, so what only a background job asks is not here.
 *
 * <p>The test reads the declarations itself. {@code @ApplicationModuleTest} would first build a model of every class of
 * the server and keep it until the JVM ends.
 */
@Tag("integration")
@ResourceLock(providers = IsolatedTests.class)
class ConnectionsStartsAloneIntegrationTest {
    private static final String ROOT = "de.tum.cit.aet.hephaestus";
    private static final Set<String> MODULES = withItsDeclaredModules("connections");

    private static final List<Class<?>> ASKED_BY_CONNECTIONS = List.of(
            ConnectedRepositories.class,
            ConversationContextLocks.class,
            GitHubGraphQlModel.class,
            GitLabGraphQlModel.class,
            WorkspaceSetup.class,
            InstanceWebhooks.class,
            ProcessedEventListener.class,
            ProviderChangesQuery.class,
            RestoreBarrierHistory.class,
            SilentModeQuery.class);

    private static final List<Class<?>> ASKED_BY_WORKSPACES = List.of(
            CitedTeamVersions.class,
            ContentAudienceGuard.class,
            MemberAiReadiness.class,
            MembershipSearch.class,
            NewWorkspaceBudgets.class,
            OperatorStatementQuery.class,
            PublicActivityPolicy.class,
            RepositoryReadersProvider.Observations.class,
            ReviewRepositoryScope.class,
            TeamDecisionReferences.class,
            TeamReviewSetupPractices.class,
            TeamStandingItems.class,
            TeamWorkReads.class,
            WorkspaceAiAvailability.class);

    private static final List<Class<?>> ASKED_BY_ACCOUNTS = List.of(
            AccountCapturedWorkExport.class,
            AccountConversationExport.class,
            AccountFeedbackExport.class,
            AccountMentoringPlanExport.class,
            AccountPersonalContextExport.class,
            AccountPersonalGoalExport.class,
            AccountPrivateReviewExport.class,
            AccountTeamMessageExport.class,
            ErasureReplyQueue.class,
            NotificationPreferencesExportQuery.class,
            ScmIdentityLookup.class);

    /** The root package starts too: it holds the security of each request. */
    private static final List<Class<?>> ASKED_BY_THE_ROOT_PACKAGE = List.of(PublicUsageLink.class, WebAppRelease.class);

    private static final List<Class<?>> STAND_INS = Stream.of(
                    ASKED_BY_CONNECTIONS, ASKED_BY_WORKSPACES, ASKED_BY_ACCOUNTS, ASKED_BY_THE_ROOT_PACKAGE)
            .<Class<?>>flatMap(List::stream)
            .toList();

    @SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
    @TypeExcludeFilters(OtherModules.class)
    @ActiveProfiles("test")
    @Import({
        TestAsyncConfiguration.class,
        TestTool.Stored.class,
        TestTool.Adapter.class,
        ModulesAbove.class,
        OwnDoubles.class
    })
    abstract static class Server {
        @DynamicPropertySource
        static void configureProperties(DynamicPropertyRegistry registry) {
            // Its own database: the cases claim the next event of the instance, and no other server knows the tool.
            var database = PostgreSQLTestContainer.createApplicationDatabase("connections_alone");
            registry.add("spring.datasource.url", database::jdbcUrl);
            registry.add("spring.datasource.username", database::username);
            registry.add("spring.datasource.password", database::password);
            registry.add("spring.liquibase.enabled", () -> "false");
            // The test profile turns on every other tool, and a tool that is off asks nothing.
            registry.add("hephaestus.integration.outline.enabled", () -> "true");
        }
    }

    private static @Nullable ConfigurableApplicationContext server;

    private final ConfigurableListableBeanFactory beans =
            Objects.requireNonNull(server).getBeanFactory();
    private final ConnectionRepository connections = beans.getBean(ConnectionRepository.class);
    private final ConnectionLifecycle lifecycle = beans.getBean(ConnectionLifecycle.class);
    private final ProviderEventConsumer consumer = beans.getBean(ProviderEventConsumer.class);
    private final TestTool.Received received = beans.getBean(TestTool.Received.class);
    private final JdbcTemplate jdbc = beans.getBean(JdbcTemplate.class);
    private final WebTestClient http = WebTestClient.bindToServer()
            .baseUrl(ApiWebTestClient.root(Objects.requireNonNull(server), ApiPath.PREFIX))
            .responseTimeout(Duration.ofSeconds(30))
            .build();

    /** The team of the tool that the test connects, and the account that connects it. */
    private final String team = Unique.name("team");

    private final long admin = Objects.requireNonNull(beans.getBean(AccountRepository.class)
            .save(new Account("Workspace admin"))
            .getId());

    @BeforeAll
    static void startTheModule() {
        server = OwnApplication.start(Server.class);
    }

    @AfterAll
    static void stopTheModule() {
        if (server != null) server.close();
    }

    @BeforeEach
    void forgetWhatTheToolReceived() {
        received.events().clear();
        received.erased().clear();
        received.removed().clear();
        received.answers().clear();
    }

    /** Shows a declared module that has no bean here, and a bean of another module that an import brings in. */
    @Test
    void shouldStartExactlyTheModulesThatConnectionsDeclares() {
        String root = ROOT + ".";
        var started = new TreeSet<String>();
        for (String name : beans.getBeanDefinitionNames()) {
            var type = beans.getType(name, false);
            if (type != null && type.getPackageName().startsWith(root)) {
                started.add(type.getPackageName().substring(root.length()).split("\\.", 2)[0]);
            }
        }
        started.remove("testconfig");

        assertThat(started).isEqualTo(MODULES);
    }

    @Test
    void shouldScanTheEntitiesAndRepositoriesOfEachModuleThatStarts() {
        var packages = MODULES.stream().map(module -> ROOT + "." + module).toList();

        assertThat(ModulesAbove.class.getAnnotation(EntityScan.class).value())
                .containsExactlyInAnyOrderElementsOf(packages);
        assertThat(ModulesAbove.class.getAnnotation(EnableJpaRepositories.class).value())
                .containsExactlyInAnyOrderElementsOf(packages);
    }

    @Test
    void shouldHaveNoStandInThatNoBeanAsksFor() {
        assertThat(STAND_INS)
                .filteredOn(type -> beans.getDependentBeans(type.getName()).length == 0)
                .isEmpty();
    }

    @Test
    void shouldStoreAndHandleOneEventOfTheNewToolForItsWorkspaceOnly() {
        var connected = connection(connect(workspace(), team));
        connect(workspace(), Unique.name("team"));

        deliver("signed", HttpStatus.ACCEPTED);
        deliver("signed", HttpStatus.ACCEPTED);

        assertThat(jdbc.queryForList(
                        "SELECT workspace_id FROM provider_event WHERE delivery_key = ?", Long.class, delivery()))
                .as("one event for the workspace of the team, also when the tool sends it again")
                .containsExactly(connected.getWorkspaceId());
        assertThat(consumer.claimAndHandle()).isTrue();
        assertThat(consumer.claimAndHandle()).isFalse();
        assertThat(received.events()).singleElement().satisfies(event -> {
            assertThat(event.subject()).isEqualTo("figma." + team + ".changed");
            assertThat(event.header(ProviderEvent.SOURCE_SERVER_URL)).isEqualTo(TestTool.SERVER);
        });
    }

    @Test
    void shouldRefuseADeliveryThatTheNewToolDidNotSign() {
        connect(workspace(), team);

        deliver("forged", HttpStatus.UNAUTHORIZED);

        assertThat(storedEvents()).isZero();
    }

    @Test
    void shouldReportATokenThatTheNewToolRefusesUntilAnAdminReplacesIt() {
        var workspace = workspace();
        var connected = connect(workspace, team);
        received.answers().add(new TestTool.Answer.TokenRefused());

        deliver("signed", HttpStatus.ACCEPTED);
        assertThat(consumer.claimAndHandle()).isTrue();

        assertThat(read(workspace).problem()).satisfies(problem -> {
            assertThat(problem.type()).isEqualTo(ConnectionProblemType.CREDENTIAL_REFUSED);
            assertThat(problem.action()).isEqualTo(ConnectionProblemAction.REPLACE_TOKEN);
        });

        http.put()
                .uri("/workspaces/{slug}/connections/{id}/token", workspace.getWorkspaceSlug(), connected.id())
                .headers(this::signIn)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("token", team))
                .exchange()
                .expectStatus()
                .isNoContent()
                .expectBody(Void.class);

        assertThat(read(workspace).problem()).isNull();
        makeTheEventDue();
        assertThat(consumer.claimAndHandle()).isTrue();
        assertThat(received.events()).as("the event waited for the new token").hasSize(1);
    }

    @Test
    void shouldHandleAnEventOnlyAfterTheTimeThatTheNewToolNames() {
        connect(workspace(), team);
        var until = Instant.now().plus(Duration.ofMinutes(10));
        received.answers().add(new TestTool.Answer.WaitUntil(until));

        deliver("signed", HttpStatus.ACCEPTED);
        assertThat(consumer.claimAndHandle()).isTrue();

        assertThat(consumer.claimAndHandle())
                .as("nothing is due before the time")
                .isFalse();
        assertThat(Objects.requireNonNull(jdbc.queryForObject(
                                "SELECT available_at FROM provider_event WHERE delivery_key = ?",
                                Timestamp.class,
                                delivery()))
                        .toInstant())
                .isAfter(until.minusSeconds(1));
        assertThat(received.events()).isEmpty();

        makeTheEventDue();
        assertThat(consumer.claimAndHandle()).isTrue();
        assertThat(received.events()).hasSize(1);
    }

    @Test
    void shouldEraseTheDataOfTheNewToolAndStoreNoFurtherEventAfterADisconnect() {
        var connected = connection(connect(workspace(), team));

        lifecycle.disconnect(
                connected,
                Cause.byAccount("DISCONNECT", "ADMIN", null, "sixth-disconnect", null),
                beans.getBean(ConnectionStrategies.class).require(TestTool.KIND));

        assertThat(state(connected)).isEqualTo(ConnectionState.DISCONNECTED);
        assertThat(received.erased()).as("the end commits before the erasure").isEmpty();
        beans.getBean(ConnectionDataSweeper.class).sweepNow();
        assertThat(received.erased()).containsExactlyElementsOf(allRowsOf(connected));
        deliver("signed", HttpStatus.ACCEPTED);
        assertThat(storedEvents()).isZero();
    }

    @Test
    void shouldRemoveWhatTheNewToolInstalledOnceWithTheTokenThatConnectedIt() {
        var workspace = workspace();
        var other = workspace();
        var connected = connect(workspace, team);
        connect(other, Unique.name("team"));

        http.delete()
                .uri("/workspaces/{slug}/connections/{id}", workspace.getWorkspaceSlug(), connected.id())
                .headers(this::signIn)
                .header(HttpHeaders.IF_MATCH, connected.etag())
                .exchange()
                .expectStatus()
                .isNoContent()
                .expectBody(Void.class);

        assertThat(received.erased()).containsExactlyElementsOf(allRowsOf(connection(connected)));
        assertThat(received.removed())
                .containsExactly(new TestTool.Removed(team, new BearerToken(TestTool.TOKEN_PREFIX + team, null)));
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM provider_resource_operation WHERE resource_id = ?", Long.class, team))
                .as("the tool confirmed the removal, so none waits")
                .isZero();
        assertThat(connections.findByWorkspaceId(Objects.requireNonNull(other.getId())))
                .singleElement()
                .extracting(Connection::getState)
                .isEqualTo(ConnectionState.ACTIVE);
    }

    @Test
    void shouldReadAndDisconnectAStoredConnectionOfAWithdrawnTool() {
        withdrawTheTool();
        var stored = store();

        lifecycle.disconnect(stored, Cause.byAccount("DISCONNECT", "ADMIN", null, "withdrawn-disconnect", null), null);

        assertThat(state(stored)).isEqualTo(ConnectionState.DISCONNECTED);
    }

    @Test
    void shouldEndAConnectionOfAWithdrawnToolThatARestoreBroughtBack() {
        withdrawTheTool();
        var stored = store();
        long workspaceId = stored.getWorkspaceId();
        long id = Objects.requireNonNull(stored.getId());
        var restored = beans.getBean(RestoredDisconnects.class);

        assertThat(restored.disconnectAgain(workspaceId, id)).isTrue();
        assertThat(restored.disconnectAgain(workspaceId, id))
                .as("a second recovery finds nothing to end")
                .isFalse();

        assertThat(state(stored)).isEqualTo(ConnectionState.DISCONNECTED);
        assertThat(received.erased()).as("no adapter is there to erase").isEmpty();
    }

    /** From now on, this version connects every tool but this one, whose stored settings it still reads. */
    private void withdrawTheTool() {
        OwnDoubles.use(
                beans.getBean(IntegrationCatalog.class),
                new IntegrationCatalog(
                        beans.getBeanProvider(ConnectableTool.class).stream()
                                .filter(tool -> tool.kind() != TestTool.KIND)
                                .toList(),
                        beans.getBeanProvider(ConnectionSettingsType.class).stream()
                                .toList()));
    }

    private Connection store() {
        var connection =
                new Connection(Objects.requireNonNull(workspace().getId()), TestTool.KIND, new TestTool.Settings(null));
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        return connections.saveAndFlush(connection);
    }

    private ConnectionState state(Connection connection) {
        return connections
                .findById(Objects.requireNonNull(connection.getId()))
                .orElseThrow()
                .getState();
    }

    /** What an erasure of the connection's data asks the tool for, in this order. */
    private static List<TestTool.ErasedRows> allRowsOf(Connection connection) {
        long id = Objects.requireNonNull(connection.getId());
        return List.of(new TestTool.ErasedRows(Rows.DERIVED, id), new TestTool.ErasedRows(Rows.SOURCE, id));
    }

    private void makeTheEventDue() {
        assertThat(jdbc.update(
                        "UPDATE provider_event SET available_at = clock_timestamp()"
                                + " WHERE state = 'QUEUED' AND delivery_key = ?",
                        delivery()))
                .isOne();
    }

    private Long storedEvents() {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT count(*) FROM provider_event WHERE delivery_key = ?", Long.class, delivery()));
    }

    private String delivery() {
        return "delivery-of-" + team;
    }

    /** As the tool does it: over HTTP, without a session. */
    private void deliver(String signature, HttpStatus expected) {
        http.post()
                .uri(URI.create(ApiWebTestClient.root(Objects.requireNonNull(server), "/webhooks/figma")))
                .contentType(MediaType.APPLICATION_JSON)
                .header(TestTool.SIGNATURE_HEADER, signature)
                .header(TestTool.DELIVERY_HEADER, delivery())
                .bodyValue(Map.of("team", team))
                .exchange()
                .expectStatus()
                .isEqualTo(expected)
                .expectBody(Void.class);
    }

    private Workspace workspace() {
        var workspace = beans.getBean(WorkspaceRepository.class)
                .save(WorkspaceTestFixtures.activeWorkspace(Unique.slug("starts-alone")));
        beans.getBean(MembershipService.class).createMembership(workspace, admin, Membership.WorkspaceRole.ADMIN);
        return workspace;
    }

    /** The session of a browser, as the sign-in gives it. */
    private void signIn(HttpHeaders headers) {
        headers.setBearerAuth(beans.getBean(HephaestusJwtIssuer.class)
                .issue(admin, TokenConstraints.session(null, Instant.now()), null)
                .value());
    }

    /** As an admin does it: the request has only the token, and the tool says which team it belongs to. */
    private ConnectionSummaryDTO connect(Workspace workspace, String connectedTeam) {
        var answer = http.post()
                .uri("/workspaces/{slug}/connections", workspace.getWorkspaceSlug())
                .headers(this::signIn)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("kind", TestTool.KIND.name(), "token", TestTool.TOKEN_PREFIX + connectedTeam))
                .exchange()
                .expectStatus()
                .isCreated()
                .expectBody(CreateConnectionResultDTO.class)
                .returnResult()
                .getResponseBody();
        var connected = Objects.requireNonNull(Objects.requireNonNull(answer).connection());
        assertThat(connected.state()).isEqualTo(ConnectionState.ACTIVE);
        return connected;
    }

    /** The one connection of the workspace, as an admin reads it. */
    private ConnectionSummaryDTO read(Workspace workspace) {
        var answer = http.get()
                .uri("/workspaces/{slug}/connections", workspace.getWorkspaceSlug())
                .headers(this::signIn)
                .exchange()
                .expectStatus()
                .isOk()
                .expectBodyList(ConnectionSummaryDTO.class)
                .hasSize(1)
                .returnResult()
                .getResponseBody();
        return Objects.requireNonNull(answer).getFirst();
    }

    private Connection connection(ConnectionSummaryDTO connected) {
        return connections.findById(connected.id()).orElseThrow();
    }

    /** The module and each module that its {@code package-info} names, and those that they name in turn. */
    private static Set<String> withItsDeclaredModules(String module) {
        var found = new TreeSet<String>();
        var open = new ArrayDeque<>(List.of(module));
        while (!open.isEmpty()) {
            String next = open.remove();
            if (found.add(next)) {
                Arrays.stream(declarationOf(next).allowedDependencies())
                        .map(dependency -> dependency.split("::", 2)[0])
                        .forEach(open::add);
            }
        }
        return found;
    }

    private static ApplicationModule declarationOf(String module) {
        try {
            return Objects.requireNonNull(
                    Class.forName(ROOT + "." + module + ".package-info").getAnnotation(ApplicationModule.class));
        } catch (ClassNotFoundException missing) {
            throw new AssertionError("The module " + module + " declares nothing", missing);
        }
    }

    /** Keeps the classes of every module that Connections does not declare out of the scan. */
    static final class OtherModules extends TypeExcludeFilter {
        @Override
        public boolean match(MetadataReader type, MetadataReaderFactory types) {
            String packageName =
                    ClassUtils.getPackageName(type.getClassMetadata().getClassName());
            return !packageName.equals(ROOT)
                    && !MODULES.contains(
                            packageName.substring(ROOT.length() + 1).split("\\.", 2)[0]);
        }

        // Spring's tests compare the filters of two applications, and the base class refuses that.
        @Override
        public boolean equals(@Nullable Object other) {
            return other instanceof OtherModules;
        }

        @Override
        public int hashCode() {
            return OtherModules.class.hashCode();
        }
    }

    /** The filter does not reach entities and repositories, so their packages are named here. */
    @TestConfiguration(proxyBeanMethods = false)
    @EntityScan({ROOT + ".connections", ROOT + ".accounts", ROOT + ".platform", ROOT + ".workspaces"})
    @EnableJpaRepositories({ROOT + ".connections", ROOT + ".accounts", ROOT + ".platform", ROOT + ".workspaces"})
    static class ModulesAbove {
        /**
         * Ordinary beans instead of bean overrides: when a module that starts here answers the question itself, two
         * beans answer it and the start fails.
         */
        @Bean
        static BeanDefinitionRegistryPostProcessor standIns() {
            return registry -> STAND_INS.forEach(type -> register(registry, type));
        }

        private static <T> void register(BeanDefinitionRegistry registry, Class<T> type) {
            registry.registerBeanDefinition(type.getName(), new RootBeanDefinition(type, () -> standIn(type)));
        }

        private static <T> T standIn(Class<T> type) {
            T standIn = Mockito.mock(type);
            // Each GraphQL client is built from the answers of its model, so these cannot be empty.
            if (standIn instanceof GitHubGraphQlModel model) {
                Mockito.when(model.documents()).thenReturn(name -> Mono.empty());
                Mockito.when(model.mapper()).thenReturn(new JsonMapper());
            }
            if (standIn instanceof GitLabGraphQlModel model)
                Mockito.when(model.documents()).thenReturn(name -> Mono.empty());
            // The database belongs to this server, so it may change something at a provider.
            if (standIn instanceof ProviderChangesQuery changes)
                Mockito.when(changes.providerChangesAllowed()).thenReturn(true);
            return standIn;
        }

        /** Connections refuses to start with a tool whose data nobody erases, so these answer for the shipped ones. */
        @Bean
        ConnectionDataErasure derivedRows() {
            return new NoErasure(Rows.DERIVED);
        }

        @Bean
        ConnectionDataErasure sourceRows() {
            return new NoErasure(Rows.SOURCE);
        }
    }

    private record NoErasure(Rows rows) implements ConnectionDataErasure {
        @Override
        public boolean covers(IntegrationKind kind) {
            return kind != TestTool.KIND;
        }

        @Override
        public Set<Erased> erases(IntegrationKind kind) {
            return Set.of();
        }

        @Override
        public Set<Kept> keeps(IntegrationKind kind) {
            return Set.of();
        }

        @Override
        public void erase(WorkspaceConnectionRef connection) {}
    }
}
