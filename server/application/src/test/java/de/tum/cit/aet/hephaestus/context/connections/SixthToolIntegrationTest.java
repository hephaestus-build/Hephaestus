package de.tum.cit.aet.hephaestus.context.connections;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionDataErasure;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionDataErasure.Rows;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionDataSweeper;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLifecycle;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLifecycle.Cause;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRequestType;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionStrategies;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionSummaryDTO;
import de.tum.cit.aet.hephaestus.context.connections.connection.CreateConnectionRequest;
import de.tum.cit.aet.hephaestus.context.connections.connection.CreateConnectionResultDTO;
import de.tum.cit.aet.hephaestus.context.connections.connection.ErasureProgress;
import de.tum.cit.aet.hephaestus.context.connections.connection.RemovalCredentials;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectableTool;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionStrategy;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.context.connections.integrations.DisconnectEffects.Erased;
import de.tum.cit.aet.hephaestus.context.connections.integrations.DisconnectEffects.Kept;
import de.tum.cit.aet.hephaestus.context.connections.integrations.DisconnectEffects.ProviderStep;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Kind;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderResource;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderResourceAdapter;
import de.tum.cit.aet.hephaestus.context.connections.integrations.TokenCheck;
import de.tum.cit.aet.hephaestus.context.connections.integrations.VerifiedEvent;
import de.tum.cit.aet.hephaestus.context.connections.integrations.VerifiedEvent.Team;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WebhookSignatureVerifier;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.IntegrationManifest;
import de.tum.cit.aet.hephaestus.context.sync.inbox.EventTypeKey;
import de.tum.cit.aet.hephaestus.context.sync.inbox.SubjectParser;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.platform.security.PublicApiUrls;
import de.tum.cit.aet.hephaestus.testconfig.ApiWebTestClient;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.PublicAddressRows;
import de.tum.cit.aet.hephaestus.testconfig.TestAuthUtils;
import de.tum.cit.aet.hephaestus.testconfig.WithAdminUser;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;

/**
 * A tool that no shared code knows connects with a pasted token, disconnects and leaves nothing at its provider, through
 * its own beans alone. The database has no server for it, so it receives no events.
 * {@link WithdrawnToolIntegrationTest} runs without the adapter.
 */
@Import({TestTool.Stored.class, SixthToolIntegrationTest.Adapter.class})
@WithAdminUser
class SixthToolIntegrationTest extends AbstractWorkspaceIntegrationTest {
    private static final IntegrationKind TOOL = TestTool.KIND;

    private static final String TOKEN_PREFIX = "token-of-";

    @Autowired
    private ApplicationContext context;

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
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate fixtureRows;

    @BeforeEach
    void forgetWhatTheToolReceived() {
        received.erased().clear();
        received.removed().clear();
    }

    /** The database is shared, and a server without this tool cannot read the settings of a connection of it. */
    @AfterEach
    void removeTheConnectionsOfTheTool() {
        databaseTestUtils.cleanDatabase();
    }

    @Test
    void shouldRefuseADeliveryThatTheNewToolDidNotSign() {
        connect(workspace("sixth-a"), "team-a");

        // As the tool sends it: over HTTP, without a session.
        webTestClient
                .post()
                .uri(ApiWebTestClient.root(context, "/webhooks/sixth"))
                .contentType(MediaType.APPLICATION_JSON)
                .header("X-Sixth", "forged")
                .bodyValue("{\"team\":\"team-a\"}")
                .exchange()
                .expectStatus()
                .isUnauthorized()
                .expectBody(Void.class);
    }

    @Test
    void shouldEraseTheDataOfTheNewToolAfterADisconnect() {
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
        assertThat(fixtureRows.queryForObject("SELECT count(*) FROM provider_resource_operation", Long.class))
                .as("the tool confirmed the removal, so none waits")
                .isZero();
        assertThat(connections.findByWorkspaceId(other.getId()))
                .singleElement()
                .extracting(Connection::getState)
                .isEqualTo(ConnectionState.ACTIVE);
    }

    private Workspace workspace(String slug) {
        return fixtureSql.first().bind().call(() -> {
            var workspace = workspaces.save(WorkspaceTestFixtures.activeWorkspace(slug));
            ensureAdminMembership(workspace);
            return workspace;
        });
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

    private Connection connection(long id) {
        return fixtureSql.first().bind().call(() -> connections.findById(id).orElseThrow());
    }

    /** What the adapter was asked to do. */
    record Received(List<WorkspaceConnectionRef> erased, List<Removed> removed) {}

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
        IntegrationManifest sixthManifest() {
            return new IntegrationManifest() {
                @Override
                public IntegrationKind kind() {
                    return TOOL;
                }

                @Override
                public ReviewContribution reviewContribution() {
                    return ReviewContribution.none();
                }

                @Override
                public Map<String, Kind> kinds() {
                    return Map.of();
                }
            };
        }

        @Bean
        Received received() {
            return new Received(new CopyOnWriteArrayList<>(), new CopyOnWriteArrayList<>());
        }

        @Bean
        ConnectableTool sixthTool() {
            return new ConnectableTool(TOOL, true, Set.of("/webhooks/sixth"));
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

        /** The server does not start with a verifier that has no parser for the subjects of its tool. */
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
                                "sixth." + team + ".changed", new Team(TestTool.SERVER, team, null), false, List.of());
                    });
                }
            };
        }
    }
}
