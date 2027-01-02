package de.tum.cit.aet.hephaestus.context.entities.items.conformance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.ConnectionStatus;
import de.tum.cit.aet.hephaestus.context.entities.events.DeclaredItemEventCoverage;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.IntegrationManifestRegistry;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.CopyCapability;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.IntegrationManifest;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemEventName;
import de.tum.cit.aet.hephaestus.learning.contract.ReviewedByKind;
import de.tum.cit.aet.hephaestus.learning.spi.ReviewPracticeQueries;
import de.tum.cit.aet.hephaestus.learning.spi.ReviewPracticeQueries.PracticeFacts;
import de.tum.cit.aet.hephaestus.learning.version.PracticeDefinition;
import de.tum.cit.aet.hephaestus.learning.version.PracticeGuidance;
import de.tum.cit.aet.hephaestus.learning.version.PracticeReads;
import de.tum.cit.aet.hephaestus.learning.version.ReviewOn;
import de.tum.cit.aet.hephaestus.learning.version.ReviewedBy;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.AboutRole;
import de.tum.cit.aet.hephaestus.reviews.requests.DormantBinding;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewTestData;
import de.tum.cit.aet.hephaestus.reviews.triggers.PracticeItemEventCoverage;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class FixtureIntegrationBootstrapTest extends BaseUnitTest {

    private static final long WORKSPACE_ID = 7L;

    private static final IntegrationKind UNCONNECTED_KIND = IntegrationKind.SLACK;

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

    private static DeclaredItemEventCoverage coverage(boolean connected) {
        ConnectionStatus connections = mock(ConnectionStatus.class);
        // Lenient: half these tests only ask the compiled question, which never consults a
        // connection.
        lenient()
                .when(connections.hasActive(anyLong(), eq(FixtureIntegration.KIND)))
                .thenReturn(connected);
        return new DeclaredItemEventCoverage(
                new IntegrationManifestRegistry(List.of(FixtureIntegration.manifest())), connections);
    }

    private static DeclaredItemEventCoverage splitCoverage() {
        ConnectionStatus connections = mock(ConnectionStatus.class);
        when(connections.hasActive(WORKSPACE_ID, FixtureIntegration.KIND)).thenReturn(true);
        when(connections.hasActive(WORKSPACE_ID, UNCONNECTED_KIND)).thenReturn(false);
        return new DeclaredItemEventCoverage(
                new IntegrationManifestRegistry(List.of(
                        FixtureIntegration.manifest(
                                FixtureIntegration.KIND, raises(FixtureIntegration.WIDGET_ASSEMBLED)),
                        FixtureIntegration.manifest(UNCONNECTED_KIND, raises(FixtureIntegration.WIDGET_SHIPPED)))),
                connections);
    }

    private static IntegrationManifest.ReviewContribution raises(ItemEventName event) {
        return new IntegrationManifest.ReviewContribution(
                Set.of(FixtureIntegration.WIDGET),
                Set.of(event),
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
                new ReviewOn(Arrays.stream(events).map(ItemEventName::common).toList(), Map.of()),
                null,
                AboutRole.AUTHOR,
                new PracticeReads(List.of(FixtureIntegration.need())),
                new ReviewedBy(ReviewedByKind.HEPHAESTUS, null, List.of()),
                "Check the widget.",
                null,
                false,
                new PracticeGuidance(null, null, null, null, null));
        return ReviewTestData.practice(
                WORKSPACE_ID, 1L, "assemble-widgets-carefully", definition, FixtureIntegration.WIDGET);
    }
}
