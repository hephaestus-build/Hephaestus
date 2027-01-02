package de.tum.cit.aet.hephaestus.reviews.triggers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.connections.integrations.DeliveryId;
import de.tum.cit.aet.hephaestus.context.connections.integrations.EventType;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Observation;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderVersion;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemIndexService;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.PullRequestItemDescriptor;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmLabelFixtures;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ProviderOccasion;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceFeatures;
import de.tum.cit.aet.hephaestus.organizations.workspaces.dto.UpdateWorkspaceFeaturesRequestDTO;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceQueries;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewSwitchFixtures;
import de.tum.cit.aet.hephaestus.testconfig.ToolManifests;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class ReviewTriggersTest {
    @Test
    void shouldReviewAnOpenedPullRequestOnlyWhileEachLevelHasReviewsOn() {
        var features = new WorkspaceFeatures();
        var queries = mock(WorkspaceQueries.class);
        when(queries.findById(1))
                .thenAnswer(call -> Optional.of(new WorkspaceQueries.ReviewWorkspace(
                        mock(),
                        true,
                        new WorkspaceQueries.ReviewFeatures(
                                features.getPracticesEnabled(),
                                features.getPracticeReviewEventEnabled(),
                                features.getPracticeReviewRequestEnabled(),
                                features.getBoardReviewsEnabled()))));
        var change = new PullRequestItemDescriptor();
        var items = mock(ItemIndexService.class);
        var permission = ReviewSwitchFixtures.on();
        var triggers = new ReviewTriggers(
                queries,
                new ItemDescriptorRegistry(List.of(change), ToolManifests.all()),
                ScmLabelFixtures.manifests(),
                items,
                permission);
        var event = new Observation.Observed(
                new Observation.Cause(new Receiver(1, 2), Optional.empty(), "inbox:1", Instant.EPOCH),
                Optional.of(new DeliveryId("1")),
                new Observation(
                        EventType.OPENED,
                        "11",
                        "open",
                        Optional.of(new ProviderVersion("head")),
                        Optional.empty(),
                        Optional.empty(),
                        Optional.empty(),
                        Observation.Actor.PERSON,
                        Optional.of("writer"),
                        Optional.empty(),
                        Observation.Address.SHARED));
        assertThat(triggers.enabled(event, change.kind()))
                .as("the workspace has them off")
                .isFalse();
        triggers.record(event, 11, change.kind());
        verify(items).recordObservation(any(ProviderOccasion.class));
        features.applyPatch(new UpdateWorkspaceFeaturesRequestDTO(true, null, null, null));
        assertThat(triggers.enabled(event, change.kind())).isTrue();
        when(permission.enabled()).thenReturn(false);
        assertThat(triggers.enabled(event, change.kind()))
                .as("the organization has them off")
                .isFalse();
    }
}
