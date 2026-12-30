package de.tum.cit.aet.hephaestus.work.conformance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.ConnectionStatus;
import de.tum.cit.aet.hephaestus.connections.contract.Connections;
import de.tum.cit.aet.hephaestus.connections.inbox.EventTypeKey;
import de.tum.cit.aet.hephaestus.practices.contract.ReviewedByKind;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewPracticeQueries;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewPracticeQueries.PracticeFacts;
import de.tum.cit.aet.hephaestus.practices.version.PracticeDefinition;
import de.tum.cit.aet.hephaestus.practices.version.PracticeGuidance;
import de.tum.cit.aet.hephaestus.practices.version.PracticeReads;
import de.tum.cit.aet.hephaestus.practices.version.ReviewOn;
import de.tum.cit.aet.hephaestus.practices.version.ReviewedBy;
import de.tum.cit.aet.hephaestus.reviews.review.DormantBinding;
import de.tum.cit.aet.hephaestus.reviews.review.PracticeItemEventCoverage;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewTestData;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.itemevent.DeclaredItemEventCoverage;
import de.tum.cit.aet.hephaestus.work.registry.IntegrationFrameworkBootstrap;
import de.tum.cit.aet.hephaestus.work.registry.IntegrationManifestRegistry;
import de.tum.cit.aet.hephaestus.work.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.work.registry.ReviewContractValidator;
import de.tum.cit.aet.hephaestus.work.spi.CopyCapability;
import de.tum.cit.aet.hephaestus.work.spi.IntegrationManifest;
import de.tum.cit.aet.hephaestus.work.spi.ItemEventName;
import de.tum.cit.aet.hephaestus.workspaces.spi.AboutRole;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class FixtureIntegrationBootstrapTest extends BaseUnitTest {

    private static final long WORKSPACE_ID = 7L;

    private static final IntegrationKind UNCONNECTED_KIND = IntegrationKind.SLACK;

    @Test
    void theRealBootstrapAcceptsAnIntegrationForAKindThatDoesNotExist() {
        assertThatCode(bootstrap()::validate).doesNotThrowAnyException();
    }

    @Test
    void coverageIsComputedFromDeclarationsAlone() {
        DeclaredItemEventCoverage coverage = coverage(false);

        assertThat(coverage.compiledCoverage())
                .as("both fixture events are declared raised, so both are compiled-covered")
                .containsExactlyInAnyOrder(FixtureIntegration.WIDGET_ASSEMBLED, FixtureIntegration.WIDGET_SHIPPED);
        assertThat(coverage.raisedBy(FixtureIntegration.WIDGET_SHIPPED)).containsExactly(FixtureIntegration.KIND);
    }

    @Test
    void anUnconnectedWorkspaceCoversNothingWithoutFailing() {
        // Mid-onboarding is an ordinary state, not a reason to refuse to serve the workspace.
        DeclaredItemEventCoverage coverage = coverage(false);

        assertThat(coverage.connectedCoverage(WORKSPACE_ID)).isEmpty();
        assertThat(coverage.compiledCoverage()).isNotEmpty();
    }

    @Test
    void aPracticeBoundToAnUncoveredEventIsDormantWithAReason() {
        PracticeItemEventCoverage practiceCoverage =
                practiceCoverage(false, practiceBoundTo(FixtureIntegration.WIDGET_ASSEMBLED));

        List<DormantBinding> dormant = practiceCoverage.dormantBindings(WORKSPACE_ID);

        assertThat(dormant).hasSize(1);
        assertThat(dormant.getFirst().events()).containsExactly(FixtureIntegration.WIDGET_ASSEMBLED);
        assertThat(dormant.getFirst().raisedByAnyOf())
                .as("the reason names what would report it, so it is actionable rather than" + " merely true")
                .containsExactly(FixtureIntegration.KIND);
        assertThat(dormant.getFirst().reason(event -> "Widget assembled", kind -> "Fixture"))
                .endsWith("(Widget assembled). Fixture can report them.");
    }

    @Test
    void connectingTheIntegrationEndsTheDormancy() {
        PracticeItemEventCoverage practiceCoverage =
                practiceCoverage(true, practiceBoundTo(FixtureIntegration.WIDGET_ASSEMBLED));

        assertThat(practiceCoverage.dormantBindings(WORKSPACE_ID)).isEmpty();
    }

    @Test
    void aPracticeStaysLiveWhileAnyOneOfItsEventsIsCovered() {
        // Not dormant just because one of two watched events is unreachable — that would make the
        // dormancy report noise.
        ReviewPracticeQueries repository = mock(ReviewPracticeQueries.class);
        when(repository.inUse(WORKSPACE_ID))
                .thenReturn(List.of(
                        practiceBoundTo(FixtureIntegration.WIDGET_ASSEMBLED, FixtureIntegration.WIDGET_SHIPPED)));
        PracticeItemEventCoverage practiceCoverage = new PracticeItemEventCoverage(
                splitCoverage(), FixtureIntegration.itemCatalog(), repository, new JsonMapper());

        assertThat(practiceCoverage.dormantBindings(WORKSPACE_ID)).isEmpty();
    }

    private IntegrationFrameworkBootstrap bootstrap() {
        return new IntegrationFrameworkBootstrap(
                new IntegrationManifestRegistry(List.of(FixtureIntegration.manifest())),
                () -> Map.of(
                        FixtureIntegration.KIND.path(),
                        new Connections.Tool(
                                true, FixtureIntegration.KIND.family().name(), FixtureIntegration.KIND.displayName())),
                List.of(FixtureIntegration.summaryWriter()),
                validator());
    }

    private static ReviewContractValidator validator() {
        return new ReviewContractValidator(
                new ItemDescriptorRegistry(List.of(FixtureIntegration.descriptor())),
                List.of(
                        FixtureIntegration.handler(FixtureIntegration.ASSEMBLY_EVENT),
                        FixtureIntegration.handler(FixtureIntegration.SHIPMENT_EVENT)));
    }

    private static DeclaredItemEventCoverage coverage(boolean connected) {
        ConnectionStatus connections = mock(ConnectionStatus.class);
        // Lenient: half these tests only ask the compiled question, which never consults a
        // connection.
        lenient()
                .when(connections.findActiveId(anyLong(), eq(FixtureIntegration.KIND)))
                .thenReturn(connected ? Optional.of(1L) : Optional.empty());
        return new DeclaredItemEventCoverage(
                new IntegrationManifestRegistry(List.of(FixtureIntegration.manifest())), connections);
    }

    private static DeclaredItemEventCoverage splitCoverage() {
        ConnectionStatus connections = mock(ConnectionStatus.class);
        when(connections.findActiveId(WORKSPACE_ID, FixtureIntegration.KIND)).thenReturn(Optional.of(1L));
        when(connections.findActiveId(WORKSPACE_ID, UNCONNECTED_KIND)).thenReturn(Optional.empty());
        return new DeclaredItemEventCoverage(
                new IntegrationManifestRegistry(List.of(
                        FixtureIntegration.manifest(
                                FixtureIntegration.KIND,
                                Set.of(),
                                raises(FixtureIntegration.WIDGET_ASSEMBLED, FixtureIntegration.ASSEMBLY_EVENT)),
                        FixtureIntegration.manifest(
                                UNCONNECTED_KIND,
                                Set.of(),
                                raises(FixtureIntegration.WIDGET_SHIPPED, FixtureIntegration.SHIPMENT_EVENT)))),
                connections);
    }

    private static IntegrationManifest.ReviewContribution raises(ItemEventName event, EventTypeKey producer) {
        return new IntegrationManifest.ReviewContribution(
                Set.of(FixtureIntegration.WIDGET),
                Map.of(event, Set.of(producer.eventType())),
                Map.of(FixtureIntegration.WIDGET, Set.of(CopyCapability.SUMMARY)));
    }

    private static PracticeItemEventCoverage practiceCoverage(boolean connected, PracticeFacts... practices) {
        ReviewPracticeQueries repository = mock(ReviewPracticeQueries.class);
        when(repository.inUse(WORKSPACE_ID)).thenReturn(List.of(practices));
        return new PracticeItemEventCoverage(
                coverage(connected), FixtureIntegration.itemCatalog(), repository, new JsonMapper());
    }

    private static PracticeFacts practiceBoundTo(ItemEventName... events) {
        var definition = new PracticeDefinition(
                "Assemble widgets carefully",
                new ReviewOn(List.of(events), Map.of()),
                null,
                AboutRole.AUTHOR,
                new PracticeReads(List.of(FixtureIntegration.need())),
                new ReviewedBy(ReviewedByKind.HEPHAESTUS, null, List.of()),
                "Check the widget.",
                null,
                null,
                false,
                new PracticeGuidance(null, null, null, null, null));
        return ReviewTestData.practice(
                WORKSPACE_ID, 1L, "assemble-widgets-carefully", definition, FixtureIntegration.WIDGET);
    }
}
