package de.tum.cit.aet.hephaestus.delivery.framework;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.handler.IntegrationMessageHandlerRegistry;
import de.tum.cit.aet.hephaestus.connections.spi.ApiCredentialProvider;
import de.tum.cit.aet.hephaestus.connections.spi.Capabilities;
import de.tum.cit.aet.hephaestus.connections.spi.CapabilitiesFixture;
import de.tum.cit.aet.hephaestus.connections.spi.Capability;
import de.tum.cit.aet.hephaestus.connections.spi.CapabilityImplementation;
import de.tum.cit.aet.hephaestus.connections.spi.ConnectionQueries.ConnectionView;
import de.tum.cit.aet.hephaestus.connections.spi.DeliveryRoute;
import de.tum.cit.aet.hephaestus.connections.spi.EventTypeKey;
import de.tum.cit.aet.hephaestus.connections.spi.IntegrationRef;
import de.tum.cit.aet.hephaestus.connections.spi.SubjectKeyDeriver;
import de.tum.cit.aet.hephaestus.connections.spi.SubjectParser;
import de.tum.cit.aet.hephaestus.connections.spi.WebhookSignatureVerifier;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.framework.IntegrationManifestRegistry;
import de.tum.cit.aet.hephaestus.work.framework.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.work.framework.ReviewContractValidator;
import de.tum.cit.aet.hephaestus.work.spi.IntegrationManifest;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceEventScope.Admitted;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import tools.jackson.databind.JsonNode;

class IntegrationFrameworkBootstrapTest extends BaseUnitTest {

    @Test
    void manifestWithNoCapabilitiesValidatesCleanly() {
        // Regression: an outbound-only kind declares zero capabilities. The universal
        // credential-provider bean is still required, but the per-capability
        // checks must be a no-op — and must not trip EnumSet.copyOf on the empty declared set.
        IntegrationManifestRegistry registry =
                new IntegrationManifestRegistry(List.of(manifest(IntegrationKind.SLACK, Set.of())));
        IntegrationFrameworkBootstrap bootstrap =
                bootstrap(registry, List.of(credentialProvider(IntegrationKind.SLACK)));

        assertThatCode(bootstrap::validate).doesNotThrowAnyException();
    }

    @Test
    void declaredCapabilityWithoutItsBeanFailsLoud() {
        IntegrationManifestRegistry registry = new IntegrationManifestRegistry(
                List.of(manifest(IntegrationKind.GITHUB, Set.of(Capability.WEBHOOK_INGEST))));
        // Universal beans present, but neither a WebhookSignatureVerifier nor a controller of its own.
        IntegrationFrameworkBootstrap bootstrap =
                bootstrap(registry, List.of(credentialProvider(IntegrationKind.GITHUB)));

        assertThatThrownBy(bootstrap::validate)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("GITHUB declares WEBHOOK_INGEST, but 0 beans implement it, not one");
    }

    @Test
    void shouldRefuseADeclaredCapabilityThatNoBeanImplements() {
        var registry =
                new IntegrationManifestRegistry(List.of(manifest(IntegrationKind.SLACK, Set.of(Capability.MESSAGING))));

        assertThatThrownBy(bootstrap(registry, List.of(credentialProvider(IntegrationKind.SLACK)))::validate)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("SLACK declares MESSAGING, but 0 beans implement it, not one");
    }

    @Test
    void shouldRefuseTwoBeansForOneDeclaredCapability() {
        var registry = new IntegrationManifestRegistry(
                List.of(manifest(IntegrationKind.GITLAB, Set.of(Capability.TOKEN_REFRESH))));
        var bootstrap = bootstrap(
                registry,
                List.of(
                        implementation(IntegrationKind.GITLAB, Capability.TOKEN_REFRESH),
                        implementation(IntegrationKind.GITLAB, Capability.TOKEN_REFRESH)),
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                List.of(credentialProvider(IntegrationKind.GITLAB)));

        assertThatThrownBy(bootstrap::validate)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("GITLAB declares TOKEN_REFRESH, but 2 beans implement it, not one");
    }

    @ParameterizedTest
    @EnumSource(
            value = IntegrationKind.class,
            names = {"GITLAB", "OUTLINE"})
    void shouldRefuseIncomingEventsThatNoParserReads(IntegrationKind kind) {
        var registry = new IntegrationManifestRegistry(List.of(manifest(kind, Set.of(Capability.WEBHOOK_INGEST))));

        assertThatThrownBy(bootstrap(registry, List.of(credentialProvider(kind)))::validate)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(kind + " receives deliveries, but has no SubjectParser bean");
    }

    @Test
    void shouldRefuseIncomingEventsThatReachNoConnection() {
        var kind = IntegrationKind.OUTLINE;
        var registry = new IntegrationManifestRegistry(List.of(manifest(kind, Set.of(Capability.WEBHOOK_INGEST))));
        var bootstrap = bootstrap(
                registry,
                List.of(implementation(kind, Capability.WEBHOOK_INGEST)),
                List.of(subjectParser(kind)),
                List.of(),
                List.of(),
                List.of(),
                List.of(credentialProvider(kind)));

        assertThatThrownBy(bootstrap::validate)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("OUTLINE receives deliveries, but has no DeliveryRoute bean");
    }

    @Test
    void shouldRefuseAnImplementationThatItsAdapterDoesNotDeclare() {
        var registry = new IntegrationManifestRegistry(List.of(manifest(IntegrationKind.GITLAB, Set.of())));
        var bootstrap = bootstrap(
                registry,
                List.of(implementation(IntegrationKind.GITLAB, Capability.TOKEN_REFRESH)),
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                List.of(credentialProvider(IntegrationKind.GITLAB)));

        assertThatThrownBy(bootstrap::validate)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("GITLAB does not declare TOKEN_REFRESH");
    }

    @Test
    void webhookIngestDoesNotRequireASeparateSecretSourceBean() {
        IntegrationManifestRegistry registry = new IntegrationManifestRegistry(
                List.of(manifest(IntegrationKind.SLACK, Set.of(Capability.WEBHOOK_INGEST))));
        var verifier = webhookSignatureVerifier(IntegrationKind.SLACK);
        IntegrationFrameworkBootstrap bootstrap = bootstrap(
                registry,
                List.of(verifier),
                List.of(subjectParser(IntegrationKind.SLACK)),
                List.of(verifier),
                List.of(subjectKeyDeriver(IntegrationKind.SLACK)),
                List.of(deliveryRoute(IntegrationKind.SLACK)),
                List.of(credentialProvider(IntegrationKind.SLACK)));

        assertThatCode(bootstrap::validate).doesNotThrowAnyException();
    }

    @Test
    void shouldRefuseAVerifierOfTheSharedAddressWhenNothingDerivesItsSubjects() {
        var registry = new IntegrationManifestRegistry(
                List.of(manifest(IntegrationKind.SLACK, Set.of(Capability.WEBHOOK_INGEST))));
        var verifier = webhookSignatureVerifier(IntegrationKind.SLACK);
        var bootstrap = bootstrap(
                registry,
                List.of(verifier),
                List.of(subjectParser(IntegrationKind.SLACK)),
                List.of(verifier),
                List.of(),
                List.of(deliveryRoute(IntegrationKind.SLACK)),
                List.of(credentialProvider(IntegrationKind.SLACK)));

        assertThatThrownBy(bootstrap::validate)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("SLACK receives deliveries on the shared address, but has no SubjectKeyDeriver");
    }

    @ParameterizedTest
    @EnumSource(
            value = IntegrationKind.class,
            names = {"GITLAB", "OUTLINE"})
    void aKindWithItsOwnReceiverEndpointNeedsNoSharedPathVerifierOrDeriver(IntegrationKind kind) {
        // GitLab and Outline post to their connection's route endpoint, not to /webhooks/{kind}.
        IntegrationManifestRegistry registry =
                new IntegrationManifestRegistry(List.of(manifest(kind, Set.of(Capability.WEBHOOK_INGEST))));
        IntegrationFrameworkBootstrap bootstrap = bootstrap(
                registry,
                List.of(implementation(kind, Capability.WEBHOOK_INGEST)),
                List.of(subjectParser(kind)),
                List.of(),
                List.of(),
                List.of(deliveryRoute(kind)),
                List.of(credentialProvider(kind)));

        assertThatCode(bootstrap::validate).doesNotThrowAnyException();
    }

    private static IntegrationFrameworkBootstrap bootstrap(
            IntegrationManifestRegistry registry, List<ApiCredentialProvider> credentialProviders) {
        return bootstrap(registry, List.of(), List.of(), List.of(), List.of(), List.of(), credentialProviders);
    }

    private static IntegrationFrameworkBootstrap bootstrap(
            IntegrationManifestRegistry registry,
            List<CapabilityImplementation> implementations,
            List<SubjectParser> subjectParsers,
            List<WebhookSignatureVerifier> signatureVerifiers,
            List<SubjectKeyDeriver> subjectKeyDerivers,
            List<DeliveryRoute> deliveryRoutes,
            List<ApiCredentialProvider> credentialProviders) {
        return new IntegrationFrameworkBootstrap(
                registry,
                implementations,
                subjectParsers,
                signatureVerifiers,
                subjectKeyDerivers,
                deliveryRoutes,
                credentialProviders,
                // A validator over an empty world: these tests are about capability wiring, and
                // every manifest
                // below contributes nothing to review, so the review contract has nothing to say
                // about them.
                new ReviewContractValidator(
                        new ItemDescriptorRegistry(List.of()), new IntegrationMessageHandlerRegistry(List.of())));
    }

    private static IntegrationManifest manifest(IntegrationKind kind, Set<Capability> capabilities) {
        return new IntegrationManifest() {
            @Override
            public IntegrationKind kind() {
                return kind;
            }

            @Override
            public String displayName() {
                return kind.name();
            }

            @Override
            public Capabilities capabilities() {
                return CapabilitiesFixture.declaring(capabilities);
            }

            @Override
            public ReviewContribution reviewContribution() {
                return ReviewContribution.none();
            }
        };
    }

    private static ApiCredentialProvider credentialProvider(IntegrationKind kind) {
        return new ApiCredentialProvider() {
            @Override
            public IntegrationKind kind() {
                return kind;
            }

            @Override
            public Optional<CredentialBundle> resolve(IntegrationRef ref) {
                return Optional.empty();
            }
        };
    }

    private static WebhookSignatureVerifier webhookSignatureVerifier(IntegrationKind kind) {
        return new WebhookSignatureVerifier() {
            @Override
            public IntegrationKind kind() {
                return kind;
            }

            @Override
            public VerificationResult verify(WebhookRequest request) {
                return new VerificationResult.Verified();
            }
        };
    }

    private static SubjectKeyDeriver subjectKeyDeriver(IntegrationKind kind) {
        return new SubjectKeyDeriver() {
            @Override
            public IntegrationKind kind() {
                return kind;
            }

            @Override
            public String deriveSubject(JsonNode payload, Map<String, String> headers) {
                return kind.name().toLowerCase(Locale.ROOT) + ".test";
            }

            @Override
            public String deriveDedupKey(byte[] body, Map<String, String> headers) {
                return "test";
            }
        };
    }

    private static DeliveryRoute deliveryRoute(IntegrationKind kind) {
        return new DeliveryRoute() {
            @Override
            public IntegrationKind kind() {
                return kind;
            }

            @Override
            public Set<String> filters(ConnectionView connection, Admitted workspace) {
                return Set.of();
            }

            @Override
            public boolean matches(ConnectionConfig config, long workspaceId, Map<String, String> headers) {
                return false;
            }
        };
    }

    private static CapabilityImplementation implementation(IntegrationKind kind, Capability capability) {
        return new CapabilityImplementation() {
            @Override
            public IntegrationKind kind() {
                return kind;
            }

            @Override
            public Capability capability() {
                return capability;
            }
        };
    }

    private static SubjectParser subjectParser(IntegrationKind kind) {
        return new SubjectParser() {
            @Override
            public IntegrationKind kind() {
                return kind;
            }

            @Override
            public EventTypeKey parse(String fullSubject) {
                return new EventTypeKey(kind, "test");
            }
        };
    }
}
