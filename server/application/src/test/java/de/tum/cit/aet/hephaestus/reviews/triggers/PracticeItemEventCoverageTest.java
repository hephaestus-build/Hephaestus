package de.tum.cit.aet.hephaestus.reviews.triggers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.entities.items.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemDescriptor;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemEventCoverage;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemEventDefinition;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemEventName;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.learning.spi.ReviewPracticeQueries;
import de.tum.cit.aet.hephaestus.reviews.requests.DormantBinding;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewTestData;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

@Tag("unit")
class PracticeItemEventCoverageTest {
    private final ItemDescriptor descriptor = mock(ItemDescriptor.class);
    private final ItemDescriptorRegistry catalog = mock(ItemDescriptorRegistry.class);
    private final ItemEventCoverage coverage = mock(ItemEventCoverage.class);
    private final ReviewPracticeQueries practices = mock(ReviewPracticeQueries.class);
    private final PracticeItemEventCoverage policy =
            new PracticeItemEventCoverage(coverage, catalog, practices, new JsonMapper());

    @BeforeEach
    void vocabulary() {
        when(catalog.all()).thenReturn(List.of(descriptor));
    }

    @Test
    void refusesAnAuthorableIngestedEventThatNoCompiledIntegrationProduces() {
        var name = new ItemEventName("github.pull_request.opened");
        var definition = mock(ItemEventDefinition.class);
        when(definition.name()).thenReturn(name);
        when(definition.bindableForAuthoring()).thenReturn(true);
        when(definition.trigger()).thenReturn(ItemEventDefinition.Trigger.PROVIDER);
        when(descriptor.events()).thenReturn(List.of(definition));
        when(coverage.compiledCoverage()).thenReturn(Set.of());
        assertThatThrownBy(policy::validateAuthoringVocabulary)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(name.value());
    }

    @Test
    void acceptsADeclaredInternalEventWithoutAnIngestionProducer() {
        var definition = mock(ItemEventDefinition.class);
        when(definition.name()).thenReturn(new ItemEventName("slack.thread.settled"));
        when(definition.bindableForAuthoring()).thenReturn(true);
        when(definition.trigger()).thenReturn(ItemEventDefinition.Trigger.SCHEDULED);
        when(descriptor.events()).thenReturn(List.of(definition));
        when(coverage.compiledCoverage()).thenReturn(Set.of());
        assertThatCode(policy::validateAuthoringVocabulary).doesNotThrowAnyException();
    }

    @Test
    void reportsADormantBindingOfAnActivePracticeAndNoneOfAStoppedOne() {
        var definition = mock(ItemEventDefinition.class);
        when(definition.name()).thenReturn(new ItemEventName("github.pull_request.opened"));
        when(definition.trigger()).thenReturn(ItemEventDefinition.Trigger.PROVIDER);
        when(descriptor.events()).thenReturn(List.of(definition));
        when(coverage.connectedCoverage(1)).thenReturn(Set.of());
        when(descriptor.reviewable()).thenReturn(true);
        when(descriptor.kind()).thenReturn(new ItemKind(ItemKind.GITHUB_PULL_REQUEST));
        when(practices.inUse(1))
                .thenReturn(List.of(
                        ReviewTestData.practice(1, 1, "active"),
                        ReviewTestData.stopped(ReviewTestData.practice(1, 2, "stopped"))));

        assertThat(policy.dormantBindings(1))
                .extracting(DormantBinding::practiceId)
                .containsExactly(1L);
    }
}
