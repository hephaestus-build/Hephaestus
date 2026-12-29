package de.tum.cit.aet.hephaestus.connections.provider.quillroom;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationFamily;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRequestType;
import de.tum.cit.aet.hephaestus.connections.connection.CreateConnectionRequest;
import de.tum.cit.aet.hephaestus.connections.inbox.EventTypeKey;
import de.tum.cit.aet.hephaestus.connections.inbox.SubjectParser;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectableTool;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionSettingsType;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionStrategy;
import de.tum.cit.aet.hephaestus.connections.provider.DisconnectEffects.ProviderStep;
import de.tum.cit.aet.hephaestus.connections.provider.TokenCheck;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import org.springframework.context.annotation.Bean;

public class QuillroomConnection {
    public static final String SERVER = "https://quillroom.example.test";
    public static final IntegrationKind KIND =
            new IntegrationKind("QUILLROOM", IntegrationFamily.DOCUMENTATION, "Quillroom");

    @Bean
    public static ConnectableTool quillroomTool() {
        return new ConnectableTool(KIND, true);
    }

    @Bean
    public static ConnectionSettingsType quillroomSettings() {
        return new ConnectionSettingsType(KIND, KIND.name(), Settings.class);
    }

    @Bean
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

    public record Settings(String serverUrl) implements ConnectionConfig {
        @Override
        public String configuredUrl() {
            return serverUrl;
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
    public static TokenCheck quillroomToken() {
        return new TokenCheck() {
            @Override
            public IntegrationKind kind() {
                return KIND;
            }

            @Override
            public Answer check(Question question) {
                return "fixture".equals(question.token())
                        ? new Answer.Confirmed(new Settings(SERVER))
                        : new Answer.Refused("Invalid fixture token.");
            }
        };
    }

    @Bean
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
