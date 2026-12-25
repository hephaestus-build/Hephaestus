package de.tum.cit.aet.hephaestus.connections;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonSourceNamespace;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionDataErasure;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionDataErasure.Rows;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemRecorder;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRequestType;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionService;
import de.tum.cit.aet.hephaestus.connections.connection.CreateConnectionRequest;
import de.tum.cit.aet.hephaestus.connections.connection.RemovalCredentials;
import de.tum.cit.aet.hephaestus.connections.inbox.EventAttempt;
import de.tum.cit.aet.hephaestus.connections.inbox.EventTypeKey;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEvent;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventHandler;
import de.tum.cit.aet.hephaestus.connections.inbox.SubjectParser;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectableTool;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionSettingsType;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionStrategy;
import de.tum.cit.aet.hephaestus.connections.provider.CredentialBundle;
import de.tum.cit.aet.hephaestus.connections.provider.DisconnectEffects.Erased;
import de.tum.cit.aet.hephaestus.connections.provider.DisconnectEffects.Kept;
import de.tum.cit.aet.hephaestus.connections.provider.DisconnectEffects.ProviderStep;
import de.tum.cit.aet.hephaestus.connections.provider.HeldResources;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderReply.ThrottleException;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResource;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResource.ResourceType;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResourceAdapter;
import de.tum.cit.aet.hephaestus.connections.provider.TokenCheck;
import de.tum.cit.aet.hephaestus.connections.provider.VerifiedEvent;
import de.tum.cit.aet.hephaestus.connections.provider.VerifiedEvent.Team;
import de.tum.cit.aet.hephaestus.connections.provider.WebhookSignatureVerifier;
import de.tum.cit.aet.hephaestus.connections.provider.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.workspaces.resource.IntegrationDispatchScope;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.util.LinkedCaseInsensitiveMap;
import tools.jackson.databind.JsonNode;

/**
 * A tool that exists only in the tests, for what the shared code of Connections does with a tool that it does not name.
 * It borrows the value {@link IntegrationKind#FIGMA}: no workspace can connect Figma, but the enum and the database
 * checks that name each tool have the value.
 */
public final class TestTool {
    public static final IntegrationKind KIND = IntegrationKind.FIGMA;

    /** Where the tool lives. It has one server, so no setting names it. */
    public static final String SERVER = "https://sixth.example.test";

    /** Each token names the team that it belongs to. */
    static final String TOKEN_PREFIX = "token-of-";

    static final String SIGNATURE_HEADER = "X-Sixth";

    /** The same for each repetition of one delivery. */
    static final String DELIVERY_HEADER = "X-Sixth-Delivery";

    private TestTool() {}

    public record Settings(@Nullable String teamId) implements ConnectionConfig {
        @Override
        public IntegrationKind kind() {
            return KIND;
        }

        @Override
        public @Nullable String providerAccountId() {
            return teamId;
        }

        @Override
        public CredentialUse credentialUse() {
            return CredentialUse.PASTED;
        }

        /** No connection becomes active without one, and no namespace admits the value that this tool borrows. */
        @Override
        public Optional<PersonSourceNamespace> sourceNamespace(IntegrationKind kind) {
            return Optional.of(new PersonSourceNamespace("OUTLINE", SERVER));
        }

        /** The database admits no address for a tool whose settings name no server. */
        @Override
        public Optional<String> sourceOrigin(IntegrationKind kind) {
            return Optional.empty();
        }
    }

    /** What a server needs as long as one connection of the tool is stored, also after its adapter is gone. */
    @TestConfiguration
    public static class Stored {
        @Bean
        static ConnectionSettingsType testToolSettings() {
            return new ConnectionSettingsType(KIND, KIND.name(), Settings.class);
        }

        @Bean
        HeldResources testToolResources() {
            return new HeldResources() {
                @Override
                public IntegrationKind kind() {
                    return KIND;
                }

                // One installation for the team that the connection is bound to.
                @Override
                public List<ProviderResource> of(ConnectionConfig config, @Nullable CredentialBundle credential) {
                    var team = config.providerAccountId();
                    return team == null
                            ? List.of()
                            : List.of(new ProviderResource(KIND, SERVER, ResourceType.INSTALLATION, "", team, null));
                }

                @Override
                public List<ProviderResource> lessExact(ProviderResource resource) {
                    return List.of();
                }

                @Override
                public boolean overlaps(ProviderResource owned, ProviderResource target) {
                    return false;
                }

                @Override
                public Optional<CredentialBundle> removalCredential(
                        ProviderResource target, ConnectionConfig config, Supplier<Optional<CredentialBundle>> stored) {
                    return stored.get();
                }
            };
        }
    }

    /** What the adapter was asked to do, and what the tool says to its next requests if it does not do them. */
    record Received(
            List<ProviderEvent> events, List<ErasedRows> erased, List<Removed> removed, Queue<Answer> answers) {}

    sealed interface Answer {
        record TokenRefused() implements Answer {}

        record WaitUntil(Instant until) implements Answer {}
    }

    record ErasedRows(Rows rows, long connectionId) {}

    record Removed(String team, @Nullable CredentialBundle credential) {}

    /** What an admin sends to connect the tool. */
    record ConnectRequest(String kind, String token) implements CreateConnectionRequest {
        @Override
        public IntegrationKind integration() {
            return KIND;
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
        ConnectableTool sixthTool() {
            return new ConnectableTool(KIND, true, Set.of("/webhooks/figma"));
        }

        @Bean
        ConnectionRequestType sixthRequest() {
            return new ConnectionRequestType(KIND, ConnectRequest.class);
        }

        @Bean
        ConnectionStrategy sixthStrategy() {
            return new ConnectionStrategy() {
                @Override
                public IntegrationKind kind() {
                    return KIND;
                }

                @Override
                public ConnectInitiation initiate(InitiateRequest request) {
                    return new ConnectInitiation.CheckToken(
                            new TokenCheck.Question(SERVER, Objects.requireNonNull(request.token()), null, List.of()));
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
                    return KIND;
                }

                @Override
                public TokenCheck.Answer check(Question question) {
                    String team = question.token().startsWith(TOKEN_PREFIX)
                            ? question.token().substring(TOKEN_PREFIX.length())
                            : question.token();
                    return question.accountId() == null || question.accountId().equals(team)
                            ? new TokenCheck.Answer.Confirmed(new Settings(team))
                            : new TokenCheck.Answer.Refused("This token belongs to another team.");
                }
            };
        }

        @Bean
        ProviderResourceAdapter sixthRemoval(RemovalCredentials credentials, Received received) {
            return new ProviderResourceAdapter() {
                @Override
                public IntegrationKind kind() {
                    return KIND;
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

        @Bean
        ConnectionDataErasure sixthDerivedRows(Received received) {
            return erasure(Rows.DERIVED, received);
        }

        @Bean
        ConnectionDataErasure sixthSourceRows(Received received) {
            return erasure(Rows.SOURCE, received);
        }

        private static ConnectionDataErasure erasure(Rows rows, Received received) {
            return new ConnectionDataErasure() {
                @Override
                public boolean covers(IntegrationKind kind) {
                    return kind == KIND;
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
                    received.erased().add(new ErasedRows(rows, ref.connectionId()));
                }
            };
        }

        @Bean
        WebhookSignatureVerifier sixthVerifier() {
            return new WebhookSignatureVerifier() {
                @Override
                public IntegrationKind kind() {
                    return KIND;
                }

                @Override
                public VerificationResult verify(WebhookRequest request) {
                    var headers = new LinkedCaseInsensitiveMap<String>();
                    headers.putAll(request.headers());
                    if (!"signed".equals(headers.get(SIGNATURE_HEADER)))
                        return new VerificationResult.MissingSignature();
                    String delivery = Objects.requireNonNull(headers.get(DELIVERY_HEADER));
                    return new VerificationResult.Verified(() -> delivery, payload -> {
                        String team = payload.path("team").asString();
                        return new VerifiedEvent("figma." + team + ".changed", new Team(SERVER, team), false, Map.of());
                    });
                }
            };
        }

        @Bean
        SubjectParser sixthParser() {
            return new SubjectParser() {
                @Override
                public IntegrationKind kind() {
                    return KIND;
                }

                @Override
                public EventTypeKey parse(String fullSubject) {
                    return new EventTypeKey(KIND, fullSubject.substring(fullSubject.lastIndexOf('.') + 1));
                }
            };
        }

        @Bean
        ProviderEventHandler<?> sixthHandler(
                Received received, ConnectionService tokens, ConnectionProblemRecorder recorder) {
            return new ProviderEventHandler<JsonNode>() {
                @Override
                public EventTypeKey key() {
                    return new EventTypeKey(KIND, "changed");
                }

                @Override
                public Class<JsonNode> payloadType() {
                    return JsonNode.class;
                }

                @Override
                public void handle(JsonNode payload, EventAttempt attempt) {
                    switch (received.answers().poll()) {
                        case null -> received.events().add(attempt.stored());
                        case Answer.WaitUntil wait -> throw new ThrottleException(wait.until());
                        case Answer.TokenRefused _ -> {
                            long workspaceId = Objects.requireNonNull(IntegrationDispatchScope.current()
                                    .orElseThrow()
                                    .workspaceId());
                            String token = tokens.findActiveBearerToken(workspaceId, KIND)
                                    .orElseThrow()
                                    .token();
                            recorder.observeCredential(KIND, workspaceId, token, true);
                            throw new IllegalStateException("The tool refused the token");
                        }
                    }
                }
            };
        }
    }
}
