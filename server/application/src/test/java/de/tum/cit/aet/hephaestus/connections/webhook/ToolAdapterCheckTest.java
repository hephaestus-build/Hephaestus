package de.tum.cit.aet.hephaestus.connections.webhook;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.Capability;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.CapabilityImplementation;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionQueries.ConnectionView;
import de.tum.cit.aet.hephaestus.connections.inbox.DeliveryRoute;
import de.tum.cit.aet.hephaestus.connections.inbox.EventTypeKey;
import de.tum.cit.aet.hephaestus.connections.inbox.SubjectParser;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectableTool;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.provider.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceEventScope.Admitted;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class ToolAdapterCheckTest extends BaseUnitTest {
    private static final IntegrationKind TOOL = IntegrationKind.OUTLINE;

    @Test
    void shouldAcceptAToolThatAnswersEachQuestion() {
        assertThatCode(() -> check(
                                Set.of(TOOL),
                                List.of(implementation(TOOL, Capability.WEBHOOK_INGEST)),
                                List.of(subjectParser(TOOL)),
                                List.of(deliveryRoute(TOOL)))
                        .validate())
                .doesNotThrowAnyException();
    }

    @Test
    void shouldNameEachMissingAnswerOfOneToolAtOnce() {
        assertThatThrownBy(() -> check(
                                Set.of(TOOL),
                                List.of(implementation(TOOL, Capability.WEBHOOK_INGEST)),
                                List.of(),
                                List.of())
                        .validate())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("OUTLINE receives deliveries, but has no SubjectParser bean")
                .hasMessageContaining("OUTLINE receives deliveries, but has no DeliveryRoute bean");
    }

    @Test
    void shouldAskAToolWithoutDeliveriesForNothing() {
        assertThatCode(() ->
                        check(Set.of(TOOL), List.of(), List.of(), List.of()).validate())
                .doesNotThrowAnyException();
    }

    @Test
    void shouldLeaveOutAToolThatIsTurnedOff() {
        assertThatCode(() -> check(
                                Set.of(),
                                List.of(implementation(TOOL, Capability.WEBHOOK_INGEST)),
                                List.of(),
                                List.of())
                        .validate())
                .doesNotThrowAnyException();
    }

    private static ToolAdapterCheck check(
            Set<IntegrationKind> enabled,
            List<CapabilityImplementation> implementations,
            List<SubjectParser> subjectParsers,
            List<DeliveryRoute> deliveryRoutes) {
        return new ToolAdapterCheck(
                List.of(new ConnectableTool(TOOL, enabled.contains(TOOL))),
                implementations,
                subjectParsers,
                deliveryRoutes);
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
