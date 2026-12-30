package de.tum.cit.aet.hephaestus.connections;

import static org.assertj.core.api.Assertions.assertThat;

import com.jayway.jsonpath.DocumentContext;
import com.jayway.jsonpath.JsonPath;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.Capability;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionDataErasure;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionDataErasure.Rows;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionDataSweeper;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionDetailDTO;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycle;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycle.Cause;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemAction;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemRecorder;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemType;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRequestType;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionService;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionStrategies;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionSummaryDTO;
import de.tum.cit.aet.hephaestus.connections.connection.CreateConnectionRequest;
import de.tum.cit.aet.hephaestus.connections.connection.CreateConnectionResultDTO;
import de.tum.cit.aet.hephaestus.connections.connection.ErasureProgress;
import de.tum.cit.aet.hephaestus.connections.connection.RemovalCredentials;
import de.tum.cit.aet.hephaestus.connections.contract.Event;
import de.tum.cit.aet.hephaestus.connections.contract.EventHandler;
import de.tum.cit.aet.hephaestus.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.connections.inbox.EventTypeKey;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventConsumer;
import de.tum.cit.aet.hephaestus.connections.inbox.SubjectParser;
import de.tum.cit.aet.hephaestus.connections.integrations.ConnectableTool;
import de.tum.cit.aet.hephaestus.connections.integrations.ConnectionStrategy;
import de.tum.cit.aet.hephaestus.connections.integrations.CredentialBundle;
import de.tum.cit.aet.hephaestus.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.connections.integrations.DisconnectEffects.Erased;
import de.tum.cit.aet.hephaestus.connections.integrations.DisconnectEffects.Kept;
import de.tum.cit.aet.hephaestus.connections.integrations.DisconnectEffects.ProviderStep;
import de.tum.cit.aet.hephaestus.connections.integrations.ProviderReply.ThrottleException;
import de.tum.cit.aet.hephaestus.connections.integrations.ProviderResource;
import de.tum.cit.aet.hephaestus.connections.integrations.ProviderResourceAdapter;
import de.tum.cit.aet.hephaestus.connections.integrations.TokenCheck;
import de.tum.cit.aet.hephaestus.connections.integrations.VerifiedEvent;
import de.tum.cit.aet.hephaestus.connections.integrations.VerifiedEvent.Team;
import de.tum.cit.aet.hephaestus.connections.integrations.WebhookSignatureVerifier;
import de.tum.cit.aet.hephaestus.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.connections.integrations.quillroom.QuillroomConnection;
import de.tum.cit.aet.hephaestus.platform.web.PublicApiUrls;
import de.tum.cit.aet.hephaestus.testconfig.ApiWebTestClient;
import de.tum.cit.aet.hephaestus.testconfig.PublicAddressRows;
import de.tum.cit.aet.hephaestus.testconfig.TestAuthUtils;
import de.tum.cit.aet.hephaestus.testconfig.WithAdminUser;
import de.tum.cit.aet.hephaestus.testconfig.WithUser;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.docs.item.DocumentEvents;
import de.tum.cit.aet.hephaestus.work.integrations.quillroom.QuillroomController;
import de.tum.cit.aet.hephaestus.work.integrations.quillroom.QuillroomPages;
import de.tum.cit.aet.hephaestus.work.integrations.quillroom.QuillroomStore;
import de.tum.cit.aet.hephaestus.work.integrations.quillroom.QuillroomStore.Document;
import de.tum.cit.aet.hephaestus.work.integrations.quillroom.QuillroomStore.Shelved;
import de.tum.cit.aet.hephaestus.work.integrations.quillroom.QuillroomWork;
import de.tum.cit.aet.hephaestus.work.spi.Capabilities;
import de.tum.cit.aet.hephaestus.work.spi.CapabilitiesFixture;
import de.tum.cit.aet.hephaestus.work.spi.IntegrationManifest;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemRegistration;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Membership;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.support.BeanDefinitionRegistryPostProcessor;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;

/**
 * A tool that no shared code knows connects with a pasted token, sends an event, refuses the token, asks for a wait,
 * disconnects and leaves nothing at its provider, through its own beans alone. Its source
 * namespace and the database checks that name each tool are the edits that a new tool still needs outside its folder, and
 * {@link TestTool} borrows them.
 * {@link WithdrawnToolIntegrationTest} runs without the adapter.
 * A second tool, with documents, shows its words, shelves, documents and numbers through its own beans alone.
 */
@Import({
    TestTool.Stored.class,
    SixthToolIntegrationTest.Adapter.class,
    QuillroomConnection.class,
    QuillroomWork.class,
    QuillroomPages.class,
    QuillroomController.class
})
@WithAdminUser
class SixthToolIntegrationTest extends AbstractWorkspaceIntegrationTest {
    private static final IntegrationKind TOOL = TestTool.KIND;

    private static final String TOKEN_PREFIX = "token-of-";

    private static final Instant INKED = Instant.parse("2026-03-04T10:00:00Z");

    @Autowired
    private ApplicationContext context;

    @Autowired
    private ProviderEventConsumer consumer;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private ConnectionLifecycle lifecycle;

    @Autowired
    private ConnectionDataSweeper sweeper;

    @Autowired
    private ConnectionStrategies strategies;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private WebTestClient webTestClient;

    @Autowired
    private PublicApiUrls urls;

    @Autowired
    private Received received;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ItemIndexService items;

    @Autowired
    private QuillroomStore store;

    @BeforeEach
    void forgetWhatTheToolReceived() {
        received.events().clear();
        received.erased().clear();
        received.removed().clear();
        received.answers().clear();
    }

    /** The database is shared, and a server without this tool cannot read the settings of a connection of it. */
    @AfterEach
    void removeTheConnectionsOfTheTool() {
        databaseTestUtils.cleanDatabase();
    }

    @Test
    void shouldStoreAndHandleOneEventOfTheNewToolForItsWorkspaceOnly() {
        var connected = connection(connect(workspace("sixth-a"), "team-a").id());
        connect(workspace("sixth-b"), "team-b");

        deliver("signed", HttpStatus.ACCEPTED);
        deliver("signed", HttpStatus.ACCEPTED);

        assertThat(jdbc.queryForList("SELECT workspace_id FROM provider_event WHERE provider = 'figma'", Long.class))
                .as("one event for the workspace of the team, also when the tool sends it again")
                .containsExactly(connected.getWorkspaceId());
        assertThat(consumer.claimAndHandle()).isTrue();
        assertThat(consumer.claimAndHandle()).isFalse();
        assertThat(received.events()).singleElement().satisfies(event -> {
            assertThat(event.tool()).isEqualTo(TOOL.path());
            assertThat(event.name()).isEqualTo("changed");
            assertThat(event.workspaceId()).isEqualTo(connected.getWorkspaceId());
        });
        assertThat(jdbc.queryForObject(
                        "SELECT subject FROM provider_event WHERE provider = 'figma' AND workspace_id = ?",
                        String.class,
                        connected.getWorkspaceId()))
                .isEqualTo("figma.team-a.changed");
        assertThat(jdbc.queryForObject(
                        "SELECT source_server_url FROM provider_event WHERE provider = 'figma' AND workspace_id = ?",
                        String.class,
                        connected.getWorkspaceId()))
                .isEqualTo(TestTool.SERVER);
    }

    @Test
    void shouldRefuseADeliveryThatTheNewToolDidNotSign() {
        connect(workspace("sixth-a"), "team-a");

        deliver("forged", HttpStatus.UNAUTHORIZED);

        assertThat(jdbc.queryForObject("SELECT count(*) FROM provider_event", Long.class))
                .isZero();
    }

    @Test
    void shouldReportATokenThatTheNewToolRefusesUntilAnAdminReplacesIt() {
        var workspace = workspace("sixth-a");
        var connected = connect(workspace, "team-a");
        received.answers().add(new ToolResponse.TokenRefused());
        deliver("signed", HttpStatus.ACCEPTED);

        assertThat(consumer.claimAndHandle()).isTrue();

        assertThat(read(workspace).problem()).satisfies(problem -> {
            assertThat(problem.type()).isEqualTo(ConnectionProblemType.CREDENTIAL_REFUSED);
            assertThat(problem.action()).isEqualTo(ConnectionProblemAction.REPLACE_TOKEN);
        });
        webTestClient
                .put()
                .uri("/workspaces/{slug}/connections/{id}/token", workspace.getWorkspaceSlug(), connected.id())
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("token", "team-a"))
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
        connect(workspace("sixth-a"), "team-a");
        var until = Instant.now().plus(Duration.ofMinutes(10));
        received.answers().add(new ToolResponse.WaitUntil(until));
        deliver("signed", HttpStatus.ACCEPTED);

        assertThat(consumer.claimAndHandle()).isTrue();

        assertThat(consumer.claimAndHandle())
                .as("nothing is due before the time")
                .isFalse();
        assertThat(Objects.requireNonNull(
                                jdbc.queryForObject("SELECT available_at FROM provider_event", Timestamp.class))
                        .toInstant())
                .isAfter(until.minusSeconds(1));
        assertThat(received.events()).isEmpty();
        makeTheEventDue();
        assertThat(consumer.claimAndHandle()).isTrue();
        assertThat(received.events()).hasSize(1);
    }

    @Test
    void shouldEraseTheDataOfTheNewToolAndStoreNoFurtherEventAfterADisconnect() {
        var connected = connection(connect(workspace("sixth-a"), "team-a").id());

        lifecycle.disconnect(
                connected,
                Cause.byAccount("DISCONNECT", "ADMIN", null, "sixth-disconnect", null),
                strategies.require(TOOL));

        assertThat(connections.findById(Objects.requireNonNull(connected.getId())))
                .get()
                .extracting(Connection::getState)
                .isEqualTo(ConnectionState.DISCONNECTED);
        assertThat(received.erased()).as("the end commits before the erasure").isEmpty();
        sweeper.sweepNow();
        assertThat(received.erased())
                .extracting(WorkspaceConnectionRef::workspaceId)
                .containsExactly(connected.getWorkspaceId());
        deliver("signed", HttpStatus.ACCEPTED);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM provider_event", Long.class))
                .isZero();
    }

    @Test
    void shouldRemoveWhatTheNewToolInstalledOnceWithTheTokenThatConnectedIt() {
        PublicAddressRows.belongTo(jdbc, urls);
        var workspace = workspace("sixth-a");
        var other = workspace("sixth-b");
        var connected = connect(workspace, "team-a");
        connect(other, "team-b");

        webTestClient
                .delete()
                .uri("/workspaces/{slug}/connections/{id}", workspace.getWorkspaceSlug(), connected.id())
                .headers(TestAuthUtils.withCurrentUser())
                .header(HttpHeaders.IF_MATCH, connected.etag())
                .exchange()
                .expectStatus()
                .isNoContent()
                .expectBody(Void.class);

        assertThat(received.removed())
                .containsExactly(new Removed("team-a", new BearerToken(TOKEN_PREFIX + "team-a", null)));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM provider_resource_operation", Long.class))
                .as("the tool confirmed the removal, so none waits")
                .isZero();
        assertThat(connections.findByWorkspaceId(other.getId()))
                .singleElement()
                .extracting(Connection::getState)
                .isEqualTo(ConnectionState.ACTIVE);
    }

    @Test
    @WithUser
    void shouldShowTheWordsShelvesDocumentsAndNumbersOnlyToWhomTheToolLetsRead() {
        var library = library();
        var plan = shelve(library, 1L, "Plan", "Drafts", Set.of(library.reader()));
        var notes = shelve(library, 2L, "Notes", "Drafts", Set.of(library.reader()));
        shelve(library, 3L, "Letter", "Letters", Set.of(library.reader()));
        var sealed = shelve(library, 4L, "Sealed", "Sealed", Set.of());

        assertThat(show("/tools", true).<List<Object>>read("$[?(@.key=='QUILLROOM')].types[*]"))
                .hasSize(1);
        assertThat(show("/work/quillroom/shelves", true).<List<String>>read("$[*].name"))
                .containsExactly("Drafts", "Letters");
        String drafts = show("/work/quillroom/shelves", true).read("$[0].id");

        String cursor = show("/work/quillroom/documents?size=2", true).read("$.nextCursor");
        assertThat(show("/work/quillroom/documents?size=2&cursor=" + cursor, true)
                        .<List<String>>read("$.content[*].id"))
                .containsExactly(plan);
        assertThat(show("/work/quillroom/documents?shelf=" + drafts, true).<List<String>>read("$.content[*].id"))
                .containsExactly(notes, plan);
        assertThat(show("/work/quillroom/insights", true).<Integer>read("$.documents.count"))
                .isEqualTo(3);
        List<String> queries = show("/work/quillroom/insights", true).read("$.shelves[*].documents.query");
        List<Integer> counts = show("/work/quillroom/insights", true).read("$.shelves[*].documents.count");
        assertThat(queries).hasSize(2);
        for (int at = 0; at < queries.size(); at++)
            assertThat(show("/work/quillroom/documents?" + queries.get(at), true)
                            .<List<String>>read("$.content[*].id"))
                    .hasSize(counts.get(at));
        assertThat(show("/work/quillroom/documents/" + plan, true).<String>read("$.text"))
                .isEqualTo("Text of Plan");
        assertThat(show("/work/items/" + plan, true).<String>read("$.item.reference.title"))
                .isEqualTo("Plan");

        for (var path : List.of(
                "/work/quillroom/documents/" + sealed,
                "/work/quillroom/documents?shelf=" + drafts.replace("Drafts", "Sealed"))) refuse(path, true, 404);
        for (var malformed : List.of("documents?size=51", "documents?collection=1", "insights?collection=1"))
            refuse("/work/quillroom/" + malformed, true, 400);
        refuse("/work/quillroom/documents/" + plan, false, 404);
        assertThat(show("/tools", false).<List<Object>>read("$[*]")).isEmpty();
        assertThat(show("/work/quillroom/shelves", false).<List<Object>>read("$[*]"))
                .isEmpty();
        assertThat(show("/work/quillroom/documents", false).<List<Object>>read("$.content[*]"))
                .isEmpty();
        assertThat(show("/work/quillroom/insights", false).<Integer>read("$.documents.count"))
                .isZero();
    }

    @Test
    @WithUser
    void shouldShowNoDocumentAfterTheConnectionOfItsToolEnded() {
        var library = library();
        var plan = shelve(library, 1L, "Plan", "Drafts", Set.of(library.reader()));
        assertThat(show("/tools", true).<List<Object>>read("$[*]")).hasSize(1);

        ConnectionFixtures.reachState(library.connection(), ConnectionState.DISCONNECTED);
        connections.saveAndFlush(library.connection());

        assertThat(show("/tools", true).<List<Object>>read("$[*]")).isEmpty();
        assertThat(show("/work/quillroom/shelves", true).<List<Object>>read("$[*]"))
                .isEmpty();
        assertThat(show("/work/quillroom/documents", true).<List<Object>>read("$.content[*]"))
                .isEmpty();
        refuse("/work/quillroom/documents/" + plan, true, 404);
    }

    private record Library(Workspace workspace, Connection connection, long reader) {}

    /** A workspace with a tool of documents that has no accounts to link. The mentor may read none of them. */
    private Library library() {
        var user = persistUser("testuser");
        var workspace = createWorkspace("sample", "Sample", "sample", AccountType.ORG, user);
        ensureMembership(workspace, persistUser("mentor"), Membership.WorkspaceRole.MEMBER);
        var connection = new Connection(
                Objects.requireNonNull(workspace.getId()),
                QuillroomConnection.KIND,
                new QuillroomConnection.Settings(QuillroomConnection.SERVER, "team"));
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        return new Library(workspace, connections.saveAndFlush(connection), accountId(user));
    }

    private String shelve(Library library, long source, String title, String shelf, Set<Long> readers) {
        ItemRef item = items.importRoot(
                new ItemRegistration(
                        Objects.requireNonNull(library.workspace().getId()),
                        DocumentEvents.DOCUMENT,
                        source,
                        null,
                        null),
                Objects.requireNonNull(library.connection().getId()));
        store.shelve(
                item, new Document(title, "Text of " + title), new Shelved(shelf, INKED.plusSeconds(source), readers));
        return Long.toString(item.itemId());
    }

    private DocumentContext show(String path, boolean listed) {
        var body = request(path, listed)
                .expectStatus()
                .isOk()
                .expectBody()
                .returnResult()
                .getResponseBody();
        return JsonPath.parse(new String(Objects.requireNonNull(body), StandardCharsets.UTF_8));
    }

    private void refuse(String path, boolean listed, int status) {
        request(path, listed).expectStatus().isEqualTo(status);
    }

    private WebTestClient.ResponseSpec request(String path, boolean listed) {
        var request = webTestClient.get().uri("/workspaces/sample" + path);
        if (listed) request.headers(TestAuthUtils.withCurrentUser());
        else request.headers(headers -> headers.setBearerAuth("mock-jwt-token-for-mentor-user"));
        return request.exchange();
    }

    private void makeTheEventDue() {
        assertThat(jdbc.update("UPDATE provider_event SET available_at = clock_timestamp() WHERE state = 'QUEUED'"))
                .isOne();
    }

    /** As the tool does it: over HTTP, without a session. */
    private void deliver(String signature, HttpStatus expected) {
        webTestClient
                .post()
                .uri(ApiWebTestClient.root(context, "/webhooks/figma"))
                .contentType(MediaType.APPLICATION_JSON)
                .header("X-Sixth", signature)
                .bodyValue("{\"team\":\"team-a\"}")
                .exchange()
                .expectStatus()
                .isEqualTo(expected)
                .expectBody(Void.class);
    }

    private Workspace workspace(String slug) {
        var workspace = workspaces.save(WorkspaceTestFixtures.activeWorkspace(slug));
        ensureAdminMembership(workspace);
        return workspace;
    }

    /** As an admin does it: the request has only the token, and the tool says which team it belongs to. */
    private ConnectionSummaryDTO connect(Workspace workspace, String team) {
        var answer = webTestClient
                .post()
                .uri("/workspaces/{slug}/connections", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("kind", TOOL.name(), "token", TOKEN_PREFIX + team))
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
    private ConnectionDetailDTO read(Workspace workspace) {
        var answer = webTestClient
                .get()
                .uri("/workspaces/{slug}/connections", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBodyList(ConnectionDetailDTO.class)
                .hasSize(1)
                .returnResult()
                .getResponseBody();
        return Objects.requireNonNull(answer).getFirst();
    }

    private Connection connection(long id) {
        return connections.findById(id).orElseThrow();
    }

    /** What the adapter was asked to do, and what the tool says to its next requests if it does not do them. */
    record Received(
            List<Event> events,
            List<WorkspaceConnectionRef> erased,
            List<Removed> removed,
            Queue<ToolResponse> answers) {}

    sealed interface ToolResponse {
        record TokenRefused() implements ToolResponse {}

        record WaitUntil(Instant until) implements ToolResponse {}
    }

    record Removed(String team, @Nullable CredentialBundle credential) {}

    /** What an admin sends to connect the tool. */
    record ConnectRequest(String kind, String token) implements CreateConnectionRequest {
        @Override
        public IntegrationKind integration() {
            return TOOL;
        }
    }

    /** Everything that a tool adds: one bean for each question that the shared code asks. */
    @TestConfiguration
    static class Adapter {
        /** The database fixture borrows the key of a submission adapter. Replace its manifest too. */
        @Bean
        static BeanDefinitionRegistryPostProcessor withoutSubmissionManifest() {
            return registry -> registry.removeBeanDefinition("figmaManifest");
        }

        @Bean
        IntegrationManifest sixthManifest() {
            return new IntegrationManifest() {
                @Override
                public IntegrationKind kind() {
                    return TOOL;
                }

                @Override
                public Capabilities capabilities() {
                    return CapabilitiesFixture.declaring(Set.of(Capability.WEBHOOK_INGEST));
                }

                @Override
                public ReviewContribution reviewContribution() {
                    return ReviewContribution.none();
                }
            };
        }

        @Bean
        Received received() {
            return new Received(
                    new CopyOnWriteArrayList<>(),
                    new CopyOnWriteArrayList<>(),
                    new CopyOnWriteArrayList<>(),
                    new ConcurrentLinkedQueue<>());
        }

        @Bean
        ConnectableTool sixthTool() {
            return new ConnectableTool(TOOL, true, Set.of("/webhooks/figma"));
        }

        @Bean
        ConnectionRequestType sixthRequest() {
            return new ConnectionRequestType(TOOL, ConnectRequest.class);
        }

        @Bean
        ConnectionStrategy sixthStrategy() {
            return new ConnectionStrategy() {
                @Override
                public IntegrationKind kind() {
                    return TOOL;
                }

                @Override
                public ConnectInitiation initiate(InitiateRequest request) {
                    return new ConnectInitiation.CheckToken(new TokenCheck.Question(
                            TestTool.SERVER, Objects.requireNonNull(request.token()), null, List.of()));
                }

                @Override
                public Set<ProviderStep> stepsAfterDisconnect(boolean appInstallation) {
                    return Set.of();
                }
            };
        }

        @Bean
        TokenCheck sixthTokenCheck() {
            return new TokenCheck() {
                @Override
                public IntegrationKind kind() {
                    return TOOL;
                }

                @Override
                public TokenCheck.Answer check(Question question) {
                    String team = question.token().startsWith(TOKEN_PREFIX)
                            ? question.token().substring(TOKEN_PREFIX.length())
                            : question.token();
                    return question.accountId() == null || question.accountId().equals(team)
                            ? new TokenCheck.Answer.Confirmed(new TestTool.Settings(team))
                            : new TokenCheck.Answer.Refused("This token belongs to another team.");
                }
            };
        }

        @Bean
        ProviderResourceAdapter sixthRemoval(RemovalCredentials credentials, Received received) {
            return new ProviderResourceAdapter() {
                @Override
                public IntegrationKind kind() {
                    return TOOL;
                }

                @Override
                public Removal remove(
                        ProviderResource resource,
                        List<WorkspaceConnectionRef> owners,
                        BooleanSupplier beforeDispatch) {
                    var credential =
                            credentials.removalCredential(resource, owners).orElse(null);
                    if (!beforeDispatch.getAsBoolean()) return Removal.CANCELLED;
                    received.removed().add(new Removed(resource.resourceId(), credential));
                    return Removal.TERMINAL_SUCCESS;
                }
            };
        }

        /** A submission tool has no derived rows of its own, and says so: the start refuses rows without an owner. */
        @Bean
        ConnectionDataErasure sixthDerivedRows() {
            return erasure(Rows.DERIVED, ref -> {});
        }

        @Bean
        ConnectionDataErasure sixthSourceRows(Received received) {
            return erasure(Rows.SOURCE, received.erased()::add);
        }

        private static ConnectionDataErasure erasure(Rows rows, Consumer<WorkspaceConnectionRef> erase) {
            return new ConnectionDataErasure() {
                @Override
                public boolean covers(IntegrationKind kind) {
                    return TOOL.equals(kind);
                }

                @Override
                public Rows rows() {
                    return rows;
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
                public ErasureProgress erase(WorkspaceConnectionRef ref) {
                    erase.accept(ref);
                    return ErasureProgress.DONE;
                }
            };
        }

        @Bean
        WebhookSignatureVerifier sixthVerifier() {
            return new WebhookSignatureVerifier() {
                @Override
                public IntegrationKind kind() {
                    return TOOL;
                }

                @Override
                public VerificationResult verify(WebhookRequest request) {
                    boolean signed = request.headers().entrySet().stream()
                            .anyMatch(header ->
                                    header.getKey().equalsIgnoreCase("X-Sixth") && "signed".equals(header.getValue()));
                    if (!signed) return new VerificationResult.MissingSignature();
                    return new VerificationResult.Verified(() -> "sixth-1", payload -> {
                        String team = payload.path("team").asString();
                        return new VerifiedEvent(
                                "figma." + team + ".changed", new Team(TestTool.SERVER, team), false, List.of());
                    });
                }
            };
        }

        @Bean
        SubjectParser sixthParser() {
            return new SubjectParser() {
                @Override
                public IntegrationKind kind() {
                    return TOOL;
                }

                @Override
                public EventTypeKey parse(String fullSubject) {
                    return new EventTypeKey(TOOL, fullSubject.substring(fullSubject.lastIndexOf('.') + 1));
                }
            };
        }

        @Bean
        EventHandler sixthHandler(Received received, ConnectionService tokens, ConnectionProblemRecorder recorder) {
            return new EventHandler() {
                @Override
                public String tool() {
                    return TOOL.path();
                }

                @Override
                public String eventName() {
                    return "changed";
                }

                @Override
                public Answer handle(Event delivery, EventSteps attempt) {
                    switch (received.answers().poll()) {
                        case null -> received.events().add(delivery);
                        case ToolResponse.WaitUntil wait -> throw new ThrottleException(wait.until());
                        case ToolResponse.TokenRefused _ -> {
                            long workspaceId = Objects.requireNonNull(delivery.workspaceId());
                            String token = tokens.findActiveBearerToken(workspaceId, TOOL)
                                    .orElseThrow()
                                    .token();
                            recorder.observeCredential(TOOL, workspaceId, token, true);
                            throw new IllegalStateException("The tool refused the token");
                        }
                    }
                    return new Answer.Done();
                }
            };
        }
    }
}
