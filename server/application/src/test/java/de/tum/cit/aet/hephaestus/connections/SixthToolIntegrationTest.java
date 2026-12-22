package de.tum.cit.aet.hephaestus.connections;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.ApiCredentialProvider;
import de.tum.cit.aet.hephaestus.connections.api.Capabilities;
import de.tum.cit.aet.hephaestus.connections.api.CapabilitiesFixture;
import de.tum.cit.aet.hephaestus.connections.api.Capability;
import de.tum.cit.aet.hephaestus.connections.api.ConnectionQueries.ConnectionView;
import de.tum.cit.aet.hephaestus.connections.api.DeliveryRoute;
import de.tum.cit.aet.hephaestus.connections.api.DisconnectEffects.Erased;
import de.tum.cit.aet.hephaestus.connections.api.DisconnectEffects.Kept;
import de.tum.cit.aet.hephaestus.connections.api.DisconnectEffects.ProviderStep;
import de.tum.cit.aet.hephaestus.connections.api.EventTypeKey;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationRef;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationState;
import de.tum.cit.aet.hephaestus.connections.api.ProviderEvent;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionDataSweeper;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycle;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycle.Cause;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionStrategies;
import de.tum.cit.aet.hephaestus.connections.figma.FigmaConfig;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventConsumer;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionDataErasure;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionDataErasure.Rows;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionStrategy;
import de.tum.cit.aet.hephaestus.connections.provider.IntegrationMessageHandler;
import de.tum.cit.aet.hephaestus.connections.provider.SubjectKeyDeriver;
import de.tum.cit.aet.hephaestus.connections.provider.SubjectParser;
import de.tum.cit.aet.hephaestus.connections.provider.WebhookSignatureVerifier;
import de.tum.cit.aet.hephaestus.connections.webhook.WebhookController;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.spi.IntegrationManifest;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceEventScope.Admitted;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import tools.jackson.databind.JsonNode;

/**
 * A tool that no shared code knows connects, sends an event and disconnects through its own beans alone. Figma stands
 * in for it: it has no adapter, but its enum value and the database checks that name each tool exist, and those are the
 * edits that a new tool still needs outside its folder. {@link WithdrawnToolIntegrationTest} runs without the beans.
 *
 * <p>The delivery enters at the controller, because {@code SecurityConfig} lists each open path.
 */
@Import(SixthToolIntegrationTest.Adapter.class)
class SixthToolIntegrationTest extends BaseIntegrationTest {
    private static final IntegrationKind TOOL = IntegrationKind.FIGMA;
    private static final String SERVER = "https://sixth.example.test";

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
    private Received received;

    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    void clean() {
        databaseTestUtils.cleanDatabase();
        received.events().clear();
        received.erased().clear();
    }

    @Test
    void shouldStoreAndHandleOneEventOfTheNewToolForItsWorkspaceOnly() throws Exception {
        var connected = connect("sixth-a", "team-a");
        connect("sixth-b", "team-b");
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
            assertThat(event.header(ProviderEvent.SOURCE_SERVER_URL)).isEqualTo(SERVER);
        });
    }

    @Test
    void shouldRefuseADeliveryThatTheNewToolDidNotSign() throws Exception {
        connect("sixth-a", "team-a");

        deliver(post("/webhooks/figma").content("{\"team\":\"team-a\"}"), 401);

        assertThat(jdbc.queryForObject("SELECT count(*) FROM provider_event", Long.class))
                .isZero();
    }

    @Test
    void shouldEraseTheDataOfTheNewToolAndStoreNoFurtherEventAfterADisconnect() throws Exception {
        var connected = connect("sixth-a", "team-a");

        lifecycle.disconnect(
                connected,
                Cause.byAccount("DISCONNECT", "ADMIN", null, "sixth-disconnect", null),
                strategies.require(Objects.requireNonNull(manifest).kind()));

        assertThat(connections.findById(Objects.requireNonNull(connected.getId())))
                .get()
                .extracting(Connection::getState)
                .isEqualTo(IntegrationState.UNINSTALLED);
        assertThat(received.erased()).as("the end commits before the erasure").isEmpty();
        sweeper.sweepNow();
        assertThat(received.erased())
                .extracting(IntegrationRef::workspaceId)
                .containsExactly(connected.getWorkspaceId());
        deliver(post("/webhooks/figma").header("X-Sixth", "signed").content("{\"team\":\"team-a\"}"), 202);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM provider_event", Long.class))
                .isZero();
    }

    private void deliver(MockHttpServletRequestBuilder delivery, int expected) throws Exception {
        MockMvcBuilders.standaloneSetup(webhooks).build().perform(delivery).andExpect(status().is(expected));
    }

    private Connection connect(String slug, String team) {
        var workspace = workspaces.save(WorkspaceTestFixtures.activeWorkspace(slug));
        var connection = new Connection(Objects.requireNonNull(workspace.getId()), TOOL, new FigmaConfig(team));
        ConnectionFixtures.reachState(connection, IntegrationState.ACTIVE);
        return connections.saveAndFlush(connection);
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

    /** What the adapter was asked to do. */
    record Received(List<ProviderEvent> events, List<IntegrationRef> erased) {}

    /** Everything that a tool adds: one bean for each question that the shared code asks. */
    @TestConfiguration
    static class Adapter {
        @Bean
        Received received() {
            return new Received(new CopyOnWriteArrayList<>(), new CopyOnWriteArrayList<>());
        }

        @Bean
        ConnectionStrategy sixthStrategy(Received received) {
            return new ConnectionStrategy() {
                @Override
                public IntegrationKind kind() {
                    return TOOL;
                }

                @Override
                public ConnectInitiation initiate(InitiateRequest request) {
                    throw new UnsupportedOperationException("The test stores the connection itself");
                }

                @Override
                public Set<ProviderStep> stepsAfterDisconnect(boolean appInstallation) {
                    return Set.of();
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

        private static ConnectionDataErasure erasure(Rows rows, Consumer<IntegrationRef> erase) {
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
                public void erase(IntegrationRef ref) {
                    erase.accept(ref);
                }
            };
        }

        @Bean
        ApiCredentialProvider sixthCredentials() {
            return new ApiCredentialProvider() {
                @Override
                public IntegrationKind kind() {
                    return TOOL;
                }

                @Override
                public Optional<CredentialBundle> resolve(IntegrationRef ref) {
                    return Optional.empty();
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
                    return signed ? new VerificationResult.Verified() : new VerificationResult.MissingSignature();
                }
            };
        }

        @Bean
        SubjectKeyDeriver sixthSubjects() {
            return new SubjectKeyDeriver() {
                @Override
                public IntegrationKind kind() {
                    return TOOL;
                }

                @Override
                public String deriveSubject(JsonNode payload, Map<String, String> headers) {
                    return "figma." + payload.path("team").asString() + ".changed";
                }

                @Override
                public String deriveDedupKey(byte[] body, Map<String, String> headers) {
                    return "sixth-1";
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
                    return SERVER;
                }

                @Override
                public Set<String> filters(ConnectionView connection, Admitted workspace) {
                    return Set.of("figma." + connection.providerAccountId() + ".>");
                }

                @Override
                public boolean matches(
                        ConnectionConfig config, IntegrationRef connection, Map<String, String> headers) {
                    return true;
                }
            };
        }

        @Bean
        IntegrationMessageHandler sixthHandler(Received received) {
            return new IntegrationMessageHandler() {
                @Override
                public EventTypeKey key() {
                    return new EventTypeKey(TOOL, "changed");
                }

                @Override
                public void onMessage(ProviderEvent event) {
                    received.events().add(event);
                }
            };
        }
    }
}
