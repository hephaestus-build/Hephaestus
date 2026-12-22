package de.tum.cit.aet.hephaestus.connections.webhook;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionQueries.ConnectionView;
import de.tum.cit.aet.hephaestus.connections.inbox.DeliveryRoute;
import de.tum.cit.aet.hephaestus.connections.inbox.EventTypeKey;
import de.tum.cit.aet.hephaestus.connections.inbox.SubjectParser;
import de.tum.cit.aet.hephaestus.connections.provider.Capability;
import de.tum.cit.aet.hephaestus.connections.provider.CapabilityImplementation;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.provider.IntegrationCatalog;
import de.tum.cit.aet.hephaestus.connections.provider.SubjectKeyDeriver;
import de.tum.cit.aet.hephaestus.connections.provider.WebhookSignatureVerifier;
import de.tum.cit.aet.hephaestus.connections.provider.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceEventScope.Admitted;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class ToolAdapterCheckTest extends BaseUnitTest {
    private static final IntegrationKind OWN_ADDRESS = IntegrationKind.OUTLINE;
    private static final IntegrationKind SHARED_ADDRESS = IntegrationKind.SLACK;

    @Test
    void shouldAcceptAToolWithItsOwnAddressAndNoVerifier() {
        assertThatCode(() -> check(
                                Set.of(OWN_ADDRESS),
                                List.of(implementation(OWN_ADDRESS, Capability.WEBHOOK_INGEST)),
                                List.of(subjectParser(OWN_ADDRESS)),
                                List.of(deliveryRoute(OWN_ADDRESS)),
                                List.of(),
                                List.of())
                        .validate())
                .doesNotThrowAnyException();
    }

    @Test
    void shouldAcceptAToolOnTheSharedAddressThatDerivesItsSubjects() {
        var verifier = webhookSignatureVerifier(SHARED_ADDRESS);
        assertThatCode(() -> check(
                                Set.of(SHARED_ADDRESS),
                                List.of(verifier),
                                List.of(subjectParser(SHARED_ADDRESS)),
                                List.of(deliveryRoute(SHARED_ADDRESS)),
                                List.of(verifier),
                                List.of(subjectKeyDeriver(SHARED_ADDRESS)))
                        .validate())
                .doesNotThrowAnyException();
    }

    @Test
    void shouldNameEachMissingAnswerOfOneToolAtOnce() {
        var verifier = webhookSignatureVerifier(SHARED_ADDRESS);
        assertThatThrownBy(() -> check(
                                Set.of(SHARED_ADDRESS),
                                List.of(verifier),
                                List.of(),
                                List.of(),
                                List.of(verifier),
                                List.of())
                        .validate())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("SLACK receives deliveries, but has no SubjectParser bean")
                .hasMessageContaining("SLACK receives deliveries, but has no DeliveryRoute bean")
                .hasMessageContaining("SLACK receives deliveries on the shared address, but has no SubjectKeyDeriver");
    }

    @Test
    void shouldAskAToolWithoutDeliveriesForNothing() {
        assertThatCode(() -> check(
                                Set.of(OWN_ADDRESS),
                                List.of(implementation(OWN_ADDRESS, Capability.CONNECT)),
                                List.of(),
                                List.of(),
                                List.of(),
                                List.of())
                        .validate())
                .doesNotThrowAnyException();
    }

    @Test
    void shouldLeaveOutAToolThatIsTurnedOff() {
        assertThatCode(() -> check(
                                Set.of(),
                                List.of(implementation(OWN_ADDRESS, Capability.WEBHOOK_INGEST)),
                                List.of(),
                                List.of(),
                                List.of(),
                                List.of())
                        .validate())
                .doesNotThrowAnyException();
    }

    private static ToolAdapterCheck check(
            Set<IntegrationKind> enabled,
            List<CapabilityImplementation> implementations,
            List<SubjectParser> subjectParsers,
            List<DeliveryRoute> deliveryRoutes,
            List<WebhookSignatureVerifier> signatureVerifiers,
            List<SubjectKeyDeriver> subjectKeyDerivers) {
        var tools = mock(IntegrationCatalog.Registered.class);
        when(tools.enabledKinds()).thenReturn(enabled);
        return new ToolAdapterCheck(
                tools, implementations, subjectParsers, deliveryRoutes, signatureVerifiers, subjectKeyDerivers);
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
            public boolean matches(
                    ConnectionConfig config, WorkspaceConnectionRef connection, Map<String, String> headers) {
                return false;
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
}
