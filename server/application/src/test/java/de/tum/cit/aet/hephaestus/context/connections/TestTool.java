package de.tum.cit.aet.hephaestus.context.connections;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationFamily;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.IntegrationCatalog;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectableTool;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionConfig;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionSettingsType;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle;
import de.tum.cit.aet.hephaestus.context.connections.integrations.HeldResources;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderResource;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderResource.ResourceType;
import de.tum.cit.aet.hephaestus.context.integrations.figma.connections.connection.FigmaConfig;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonSourceNamespace;
import de.tum.cit.aet.hephaestus.platform.security.ServerAddress;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;

/**
 * A tool that exists only in the tests, for what the shared code of Connections does with a tool that it does not name.
 */
public final class TestTool {
    public static final IntegrationKind KIND = new IntegrationKind("SIXTH", IntegrationFamily.DOCUMENTATION, "Sixth");

    /** Where the tool lives. An active connection names its exact server. */
    public static final String SERVER = "https://sixth.example.test";

    private TestTool() {}

    public static FigmaConfig figma(@Nullable String account) {
        return new FigmaConfig(UUID.randomUUID(), account == null ? "writer" : account, false, null);
    }

    public static Stream<IntegrationKind> connectable() {
        return IntegrationKind.linked();
    }

    /**
     * The tools whose webhook or token one connection can take over from another. GitHub has no such resource: its App
     * has one webhook for all. The double of the providers in {@code ProviderResourceAdoptionIntegrationTest} has no Figma.
     */
    public static Stream<IntegrationKind> withAdoptableResources() {
        return Stream.of(IntegrationKind.GITLAB, IntegrationKind.SLACK, IntegrationKind.OUTLINE);
    }

    public static List<ConnectableTool> tools() {
        return IntegrationKind.linked()
                .map(kind -> {
                    boolean scm = kind.family() == IntegrationFamily.SCM;
                    return new ConnectableTool(kind, true, Set.of(), null, false, scm, scm);
                })
                .toList();
    }

    public static IntegrationCatalog catalog() {
        return new IntegrationCatalog(
                tools(),
                tools().stream()
                        .map(tool -> new ConnectionSettingsType(
                                tool.kind(), tool.kind().name(), Settings.class))
                        .toList());
    }

    public record Settings(String serverUrl, @Nullable String teamId) implements ConnectionConfig {
        public Settings(@Nullable String teamId) {
            this(SERVER, teamId);
        }

        @Override
        public ServerAddress server() {
            return ServerAddress.of(serverUrl);
        }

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

        /** The test server issues identities in the documentation namespace. */
        @Override
        public Optional<PersonSourceNamespace> sourceNamespace(IntegrationKind kind) {
            return Optional.of(new PersonSourceNamespace(IdentityProviderType.OUTLINE, SERVER));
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
}
