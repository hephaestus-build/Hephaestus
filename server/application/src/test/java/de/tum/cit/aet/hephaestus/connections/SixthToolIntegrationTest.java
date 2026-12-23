package de.tum.cit.aet.hephaestus.connections;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionDataErasure;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionDataErasure.Rows;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionDataSweeper;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycle;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycle.Cause;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemAction;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemRecorder;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemType;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionQueries.ConnectionView;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRequestType;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionService;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionStrategies;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionSummaryDTO;
import de.tum.cit.aet.hephaestus.connections.connection.CreateConnectionRequest;
import de.tum.cit.aet.hephaestus.connections.connection.CreateConnectionResultDTO;
import de.tum.cit.aet.hephaestus.connections.inbox.DeliveryRoute;
import de.tum.cit.aet.hephaestus.connections.inbox.EventTypeKey;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEvent;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventConsumer;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventHandler;
import de.tum.cit.aet.hephaestus.connections.inbox.SubjectParser;
import de.tum.cit.aet.hephaestus.connections.provider.Capabilities;
import de.tum.cit.aet.hephaestus.connections.provider.CapabilitiesFixture;
import de.tum.cit.aet.hephaestus.connections.provider.Capability;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionStrategy;
import de.tum.cit.aet.hephaestus.connections.provider.CredentialBundle;
import de.tum.cit.aet.hephaestus.connections.provider.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.connections.provider.DisconnectEffects.Erased;
import de.tum.cit.aet.hephaestus.connections.provider.DisconnectEffects.Kept;
import de.tum.cit.aet.hephaestus.connections.provider.DisconnectEffects.ProviderStep;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderReply.ThrottleException;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResourceAdapter;
import de.tum.cit.aet.hephaestus.connections.provider.ReplacementCredentialCheck;
import de.tum.cit.aet.hephaestus.connections.provider.WebhookSignatureVerifier;
import de.tum.cit.aet.hephaestus.connections.provider.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.connections.webhook.WebhookController;
import de.tum.cit.aet.hephaestus.platform.web.PublicApiUrls;
import de.tum.cit.aet.hephaestus.testconfig.PublicAddressRows;
import de.tum.cit.aet.hephaestus.testconfig.TestAuthUtils;
import de.tum.cit.aet.hephaestus.testconfig.WithAdminUser;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.spi.IntegrationManifest;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.resource.IntegrationDispatchScope;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceEventScope.Admitted;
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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/**
 * A tool that no shared code knows connects with a pasted token, sends an event, refuses the token, asks for a wait,
 * disconnects and leaves nothing at its provider, through its own beans alone. Its enum value, its source namespace and the database checks that name each tool
 * are the edits that a new tool still needs outside its folder, and {@link TestTool} borrows them.
 * {@link WithdrawnToolIntegrationTest} runs without the adapter.
 *
 * <p>The delivery enters at the controller, because {@code SecurityConfig} lists each open path.
 */
@Import({TestTool.Stored.class, SixthToolIntegrationTest.Adapter.class})
@WithAdminUser
class SixthToolIntegrationTest extends AbstractWorkspaceIntegrationTest {
    private static final IntegrationKind TOOL = TestTool.KIND;

    private static final String TOKEN_PREFIX = "token-of-";

    @TestBean(name = "figmaManifest")
    private @Nullable IntegrationManifest manifest;

    @Autowired
    private WebhookController webhooks;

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

    @BeforeEach
    void forgetWhatTheToolReceived() {
        received.events().clear();
        received.erased().clear();
        received.removed().clear();
        received.answers().clear();
    }

    @Test
    void shouldStoreAndHandleOneEventOfTheNewToolForItsWorkspaceOnly() throws Exception {
        var connected = connection(connect(workspace("sixth-a"), "team-a"));
        connect(workspace("sixth-b"), "team-b");
        var delivery = post("/webhooks/figma").header("X-Sixth", "signed").content("{\"team\":\"team-a\"}");

        deliver(delivery, 202);
        deliver(delivery, 202);

        assertThat(jdbc.queryForList("SELECT workspace_id FROM provider_event WHERE provider = 'figma'", Long.class))
                .as("one event for the workspace of the team, also when the tool sends it again")
                .containsExactly(connected.getWorkspaceId());
        assertThat(consumer.claimAndHandle()).isTrue();
        assertThat(consumer.claimAndHandle()).isFalse();
        assertThat(received.events()).singleElement().satisfies(event -> {
            assertThat(event.subject()).isEqualTo("figma.team-a.changed");
            assertThat(event.header(ProviderEvent.SOURCE_SERVER_URL)).isEqualTo(TestTool.SERVER);
        });
    }

    @Test
    void shouldRefuseADeliveryThatTheNewToolDidNotSign() throws Exception {
        connect(workspace("sixth-a"), "team-a");

        deliver(post("/webhooks/figma").content("{\"team\":\"team-a\"}"), 401);

        assertThat(jdbc.queryForObject("SELECT count(*) FROM provider_event", Long.class))
                .isZero();
    }

    @Test
    void shouldReportATokenThatTheNewToolRefusesUntilAnAdminReplacesIt() throws Exception {
        var workspace = workspace("sixth-a");
        var connected = connect(workspace, "team-a");
        received.answers().add(new Answer.TokenRefused());
        deliver(post("/webhooks/figma").header("X-Sixth", "signed").content("{\"team\":\"team-a\"}"), 202);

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
                .bodyValue(Map.of("token", "replacement"))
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
    void shouldHandleAnEventOnlyAfterTheTimeThatTheNewToolNames() throws Exception {
        connect(workspace("sixth-a"), "team-a");
        var until = Instant.now().plus(Duration.ofMinutes(10));
        received.answers().add(new Answer.WaitUntil(until));
        deliver(post("/webhooks/figma").header("X-Sixth", "signed").content("{\"team\":\"team-a\"}"), 202);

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
    void shouldEraseTheDataOfTheNewToolAndStoreNoFurtherEventAfterADisconnect() throws Exception {
        var connected = connection(connect(workspace("sixth-a"), "team-a"));

        lifecycle.disconnect(
                connected,
                Cause.byAccount("DISCONNECT", "ADMIN", null, "sixth-disconnect", null),
                strategies.require(Objects.requireNonNull(manifest).kind()));

        assertThat(connections.findById(Objects.requireNonNull(connected.getId())))
                .get()
                .extracting(Connection::getState)
                .isEqualTo(ConnectionState.DISCONNECTED);
        assertThat(received.erased()).as("the end commits before the erasure").isEmpty();
        sweeper.sweepNow();
        assertThat(received.erased())
                .extracting(WorkspaceConnectionRef::workspaceId)
                .containsExactly(connected.getWorkspaceId());
        deliver(post("/webhooks/figma").header("X-Sixth", "signed").content("{\"team\":\"team-a\"}"), 202);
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

    private void makeTheEventDue() {
        assertThat(jdbc.update("UPDATE provider_event SET available_at = clock_timestamp() WHERE state = 'QUEUED'"))
                .isOne();
    }

    private void deliver(MockHttpServletRequestBuilder delivery, int expected) throws Exception {
        MockMvcBuilders.standaloneSetup(webhooks).build().perform(delivery).andExpect(status().is(expected));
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
    private ConnectionSummaryDTO read(Workspace workspace) {
        var answer = webTestClient
                .get()
                .uri("/workspaces/{slug}/connections", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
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

    static IntegrationManifest manifest() {
        return new IntegrationManifest() {
            @Override
            public IntegrationKind kind() {
                return TOOL;
            }

            @Override
            public String displayName() {
                return "Sixth";
            }

            @Override
            public Capabilities capabilities() {
                return CapabilitiesFixture.declaring(Set.of(Capability.CONNECT, Capability.WEBHOOK_INGEST));
            }

            @Override
            public ReviewContribution reviewContribution() {
                return ReviewContribution.none();
            }
        };
    }

    /** What the adapter was asked to do, and what the tool says to its next requests if it does not do them. */
    record Received(
            List<ProviderEvent> events,
            List<WorkspaceConnectionRef> erased,
            List<Removed> removed,
            Queue<Answer> answers) {}

    sealed interface Answer {
        record TokenRefused() implements Answer {}

        record WaitUntil(Instant until) implements Answer {}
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
        @Bean
        Received received() {
            return new Received(
                    new CopyOnWriteArrayList<>(),
                    new CopyOnWriteArrayList<>(),
                    new CopyOnWriteArrayList<>(),
                    new ConcurrentLinkedQueue<>());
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
                    String token = Objects.requireNonNull(request.token());
                    return new ConnectInitiation.Install(
                            new BearerToken(token, null),
                            new TestTool.Settings(token.substring(TOKEN_PREFIX.length())));
                }

                @Override
                public Set<ProviderStep> stepsAfterDisconnect(boolean appInstallation) {
                    return Set.of();
                }
            };
        }

        @Bean
        ReplacementCredentialCheck sixthReplacement() {
            return new ReplacementCredentialCheck() {
                @Override
                public IntegrationKind kind() {
                    return TOOL;
                }

                @Override
                public void requireAccess(
                        WorkspaceConnectionRef connection,
                        @Nullable String serverUrl,
                        @Nullable Long groupId,
                        String token) {}
            };
        }

        @Bean
        ProviderResourceAdapter sixthRemoval(Received received) {
            return new ProviderResourceAdapter() {
                @Override
                public IntegrationKind kind() {
                    return TOOL;
                }

                @Override
                public Removal remove(
                        Resource resource, @Nullable CredentialBundle credential, BooleanSupplier beforeDispatch) {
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
                    return kind == TOOL;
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
                public void erase(WorkspaceConnectionRef ref) {
                    erase.accept(ref);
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
                    return new VerificationResult.Verified(
                            payload -> "figma." + payload.path("team").asString() + ".changed",
                            () -> "sixth-1",
                            payload -> Map.of());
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
        DeliveryRoute sixthRoute() {
            return new DeliveryRoute() {
                @Override
                public IntegrationKind kind() {
                    return TOOL;
                }

                @Override
                public String serverUrl(ConnectionConfig config) {
                    return TestTool.SERVER;
                }

                @Override
                public Set<String> filters(ConnectionView connection, Admitted workspace) {
                    return Set.of("figma." + connection.providerAccountId() + ".>");
                }

                @Override
                public boolean matches(
                        ConnectionConfig config, WorkspaceConnectionRef connection, Map<String, String> headers) {
                    return true;
                }
            };
        }

        @Bean
        ProviderEventHandler sixthHandler(
                Received received, ConnectionService tokens, ConnectionProblemRecorder recorder) {
            return new ProviderEventHandler() {
                @Override
                public EventTypeKey key() {
                    return new EventTypeKey(TOOL, "changed");
                }

                @Override
                public void onMessage(ProviderEvent event) {
                    switch (received.answers().poll()) {
                        case null -> received.events().add(event);
                        case Answer.WaitUntil wait -> throw new ThrottleException(wait.until());
                        case Answer.TokenRefused _ -> {
                            long workspaceId = Objects.requireNonNull(IntegrationDispatchScope.current()
                                    .orElseThrow()
                                    .workspaceId());
                            String token = tokens.findActiveBearerToken(workspaceId, TOOL)
                                    .orElseThrow()
                                    .token();
                            recorder.observeCredential(TOOL, workspaceId, token, true);
                            throw new IllegalStateException("The tool refused the token");
                        }
                    }
                }
            };
        }
    }
}
