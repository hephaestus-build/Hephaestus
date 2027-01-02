package de.tum.cit.aet.hephaestus.context.connections.integrations.quillroom;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationFamily;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRequestType;
import de.tum.cit.aet.hephaestus.context.connections.connection.CreateConnectionRequest;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectableTool;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionConfig;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionSettingsType;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionStrategy;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle;
import de.tum.cit.aet.hephaestus.context.connections.integrations.DisconnectEffects.ProviderStep;
import de.tum.cit.aet.hephaestus.context.connections.integrations.HeldResources;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderResource;
import de.tum.cit.aet.hephaestus.context.connections.integrations.TokenCheck;
import de.tum.cit.aet.hephaestus.context.sync.inbox.EventTypeKey;
import de.tum.cit.aet.hephaestus.context.sync.inbox.SubjectParser;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.ServerAddress;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.context.annotation.Bean;

@TestComponent
public class QuillroomConnection {
    public static final String SERVER = "https://quillroom.example.test";
    public static final IntegrationKind KIND =
            new IntegrationKind("QUILLROOM", IntegrationFamily.DOCUMENTATION, "Quillroom");

    @Bean
    public static ConnectableTool quillroomTool() {
        return new ConnectableTool(KIND, true);
    }

    /** The token grants reads only. The adapter creates no resource at this provider. */
    @TestComponent
    public static class Stored implements HeldResources {
        @Bean
        public static ConnectionSettingsType quillroomSettings() {
            return new ConnectionSettingsType(KIND, KIND.name(), Settings.class);
        }

        @Override
        public IntegrationKind kind() {
            return KIND;
        }

        @Override
        public List<ProviderResource> of(ConnectionConfig config, @Nullable CredentialBundle credential) {
            return List.of();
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
            return Optional.empty();
        }
    }

    @Bean
    @ConditionalOnServerRole
    public static SubjectParser quillroomSubjects() {
        return new SubjectParser() {
            @Override
            public IntegrationKind kind() {
                return KIND;
            }

            @Override
            public EventTypeKey parse(String subject) {
                if (!subject.equals("quillroom.document")) throw new IllegalArgumentException("Invalid document event");
                return new EventTypeKey(KIND, "document");
            }
        };
    }

    @Bean
    public static ConnectionRequestType quillroomRequest() {
        return new ConnectionRequestType(KIND, Request.class);
    }

    public record Request(String kind, String token) implements CreateConnectionRequest {
        @Override
        public IntegrationKind integration() {
            return KIND;
        }

        @Override
        public String toString() {
            return "Quillroom request";
        }
    }

    public record Settings(String serverUrl, String teamId) implements ConnectionConfig {
        @Override
        public String providerAccountId() {
            return teamId;
        }

        @Override
        public @Nullable ServerAddress server() {
            return ServerAddress.parse(serverUrl).orElse(null);
        }

        @Override
        public IntegrationKind kind() {
            return KIND;
        }

        @Override
        public CredentialUse credentialUse() {
            return CredentialUse.PASTED;
        }
    }

    @Bean
    @ConditionalOnServerRole
    public static TokenCheck quillroomToken() {
        return new TokenCheck() {
            @Override
            public IntegrationKind kind() {
                return KIND;
            }

            @Override
            public Answer check(Question question) {
                return "fixture".equals(question.token())
                        ? new Answer.Confirmed(new Settings(SERVER, "team"))
                        : new Answer.Refused("Invalid fixture token.");
            }
        };
    }

    @Bean
    @ConditionalOnServerRole
    public static ConnectionStrategy quillroomStrategy() {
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
}
