package de.tum.cit.aet.hephaestus.reviews.runs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.entities.items.SourceKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemDescriptor;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRequestRejected;
import de.tum.cit.aet.hephaestus.reviews.workflows.spi.PinnedPractice;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

@Tag("unit")
class RunSectionsTest {
    private final JsonMapper json = new JsonMapper();
    private final ItemDescriptor item = mock(ItemDescriptor.class);

    @Test
    void requiresOnlyTheNamedPartOfASharedSource() {
        var core = new SourceKind("example.item.core");
        var link = new SourceKind("example.item.link");
        when(item.sections()).thenReturn(Map.of(core, "record", link, "closes"));
        when(item.rest()).thenReturn(Map.of(core, "commits"));
        var sections = new RunSections(List.of(item));
        var reads = RunSections.reads(item, json.readTree("""
            [{"partType":"commits","required":true},{"partType":"record","required":false},
             {"relation":"closes","required":true},{"partType":"absent","required":false}]
            """));
        var practice = mock(PinnedPractice.class);
        when(practice.questions()).thenReturn(new PinnedPractice.Questions(1, null, "Clear?", "", reads));
        assertThat(sections.required(practice)).containsExactly("commits", "closes");
        assertThat(sections.holds(core, "commits")).isTrue();
        assertThat(sections.holds(link, "commits")).isFalse();
    }

    @Test
    void refusesARequiredPartWithoutASource() {
        var reads = json.readTree("""
            [{"partType":"absent","required":true}]
            """);
        assertThatThrownBy(() -> RunSections.reads(item, reads)).isInstanceOf(ReviewRequestRejected.class);
    }
}
