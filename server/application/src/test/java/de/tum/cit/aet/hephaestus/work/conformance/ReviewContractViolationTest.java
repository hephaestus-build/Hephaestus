package de.tum.cit.aet.hephaestus.work.conformance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.inbox.EventTypeKey;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.chat.item.ThreadEvents;
import de.tum.cit.aet.hephaestus.work.chat.item.ThreadItemDescriptor;
import de.tum.cit.aet.hephaestus.work.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.work.registry.ReviewContractValidator;
import de.tum.cit.aet.hephaestus.work.spi.CopyCapability;
import de.tum.cit.aet.hephaestus.work.spi.IntegrationManifest;
import de.tum.cit.aet.hephaestus.work.spi.ItemEventName;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class ReviewContractViolationTest extends BaseUnitTest {
    @Test
    void shouldRejectDuplicateKindsAtStartup() {
        assertThatThrownBy(() -> new ItemDescriptorRegistry(
                        List.of(FixtureIntegration.descriptor(), FixtureIntegration.descriptor())))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void shouldRefuseUndeclaredEvents() {
        var contribution = new IntegrationManifest.ReviewContribution(
                Set.of(FixtureIntegration.WIDGET),
                Map.of(
                        new ItemEventName("fixture.widget.recalled"),
                        Set.of(FixtureIntegration.ASSEMBLY_EVENT.eventType())),
                Map.of());
        assertThat(validator().validateContribution(FixtureIntegration.manifest(Set.of(), contribution)))
                .anyMatch(v -> v.contains("Undeclared item event"));
    }

    @Test
    void shouldRefuseAnEventOfAnUnobservedKind() {
        var contribution = new IntegrationManifest.ReviewContribution(
                Set.of(), FixtureIntegration.manifest().reviewContribution().raises(), Map.of());
        assertThat(validator().validateContribution(FixtureIntegration.manifest(Set.of(), contribution)))
                .anyMatch(v -> v.contains("Undeclared item event"));
    }

    @Test
    void shouldRefuseAProviderClaimOnAScheduledEvent() {
        var contribution = new IntegrationManifest.ReviewContribution(
                Set.of(ThreadEvents.THREAD), Map.of(ThreadEvents.SETTLED, Set.of("message")), Map.of());
        var validator = new ReviewContractValidator(
                new ItemDescriptorRegistry(List.of(new ThreadItemDescriptor())),
                List.of(FixtureIntegration.handler(new EventTypeKey(IntegrationKind.SLACK, "message"))));
        assertThat(validator.validateContribution(
                        FixtureIntegration.manifest(IntegrationKind.SLACK, Set.of(), contribution)))
                .containsExactly("Undeclared item event: " + ThreadEvents.SETTLED);
    }

    @Test
    void shouldRefuseAnEventWithoutProducers() {
        var contribution = new IntegrationManifest.ReviewContribution(
                Set.of(FixtureIntegration.WIDGET), Map.of(FixtureIntegration.WIDGET_ASSEMBLED, Set.of()), Map.of());
        assertThat(validator().validateContribution(FixtureIntegration.manifest(Set.of(), contribution)))
                .containsExactly("Missing event provenance: " + FixtureIntegration.WIDGET_ASSEMBLED);
    }

    @Test
    void shouldRequireEveryProducerToHaveAHandlerForThisTool() {
        var assembly = FixtureIntegration.ASSEMBLY_EVENT;
        var shipment = FixtureIntegration.SHIPMENT_EVENT;
        var contribution = new IntegrationManifest.ReviewContribution(
                Set.of(FixtureIntegration.WIDGET),
                Map.of(FixtureIntegration.WIDGET_SHIPPED, Set.of(assembly.eventType(), shipment.eventType())),
                Map.of());
        var validator = new ReviewContractValidator(
                FixtureIntegration.itemCatalog(),
                List.of(
                        FixtureIntegration.handler(assembly),
                        FixtureIntegration.handler(new EventTypeKey(IntegrationKind.SLACK, shipment.eventType()))));
        assertThat(validator.validateContribution(FixtureIntegration.manifest(Set.of(), contribution)))
                .containsExactly("Missing event handler: " + shipment);
    }

    @Test
    void shouldRefuseProviderClaimOfLocalDelivery() {
        var contribution = new IntegrationManifest.ReviewContribution(
                Set.of(FixtureIntegration.WIDGET),
                Map.of(),
                Map.of(FixtureIntegration.WIDGET, Set.of(CopyCapability.PRACTICE_PAGE)));
        assertThat(validator().validateContribution(FixtureIntegration.manifest(Set.of(), contribution)))
                .anyMatch(v -> v.contains("local delivery"));
    }

    private ReviewContractValidator validator() {
        return new ReviewContractValidator(
                new ItemDescriptorRegistry(List.of(FixtureIntegration.descriptor())), List.of());
    }
}
