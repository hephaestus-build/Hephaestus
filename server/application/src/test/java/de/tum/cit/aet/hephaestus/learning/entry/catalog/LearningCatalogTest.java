package de.tum.cit.aet.hephaestus.learning.entry.catalog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.learning.LearningSource;
import de.tum.cit.aet.hephaestus.learning.LearningType;
import de.tum.cit.aet.hephaestus.learning.entry.catalog.LearningCatalog.State;
import de.tum.cit.aet.hephaestus.learning.entry.catalog.LearningCatalogRepository.Row;
import de.tum.cit.aet.hephaestus.learning.entry.catalog.dto.CatalogContentDTO;
import de.tum.cit.aet.hephaestus.learning.entry.dto.LearningContentDTO;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** What an upgrade does with the changes of the instance admins. No test server can bring a second release. */
@Tag("unit")
class LearningCatalogTest {
    private static final String KEY = "small-tests";
    private static final CatalogContentDTO EARLIER = content("Small tests");
    private static final CatalogContentDTO LATER = content("Smaller tests");
    private static final CatalogContentDTO OURS = content("Our tests");

    private final LearningCatalogRepository stored = mock(LearningCatalogRepository.class);
    private final BundledLearning release = mock(BundledLearning.class);
    private final LearningCatalog catalog = new LearningCatalog(stored, JsonMapper.shared(), release);

    @Test
    void shouldAskTheAdminWhenTheReleaseChangesATextThatTheyReplaced() {
        when(stored.all()).thenReturn(Map.of(KEY, new Row(LearningType.PRACTICE, OURS, EARLIER, null, true)));

        ships(EARLIER);
        assertThat(catalog.entries())
                .singleElement()
                .satisfies(entry -> assertThat(entry.state()).isEqualTo(State.CHANGED_HERE));

        ships(LATER);
        assertThat(catalog.entries()).singleElement().satisfies(entry -> {
            assertThat(entry.state()).isEqualTo(State.RELEASE_WAITING);
            assertThat(entry.content()).as("workspaces still get our text").isEqualTo(OURS);
            assertThat(entry.released()).isEqualTo(LATER);
        });
    }

    @Test
    void shouldKeepAChangedEntryThatTheReleaseDroppedButNoUnchangedOne() {
        when(release.entries()).thenReturn(Map.of());
        when(stored.all())
                .thenReturn(Map.of(
                        KEY,
                        new Row(LearningType.PRACTICE, OURS, EARLIER, null, true),
                        "hidden-before",
                        new Row(LearningType.PRACTICE, null, null, null, false)));

        assertThat(catalog.entries()).singleElement().satisfies(entry -> {
            assertThat(entry.key()).isEqualTo(KEY);
            assertThat(entry.state()).isEqualTo(State.NO_LONGER_RELEASED);
        });
    }

    private void ships(CatalogContentDTO content) {
        when(release.entries()).thenReturn(Map.of(KEY, new BundledLearning.Entry(LearningType.PRACTICE, content)));
    }

    private static CatalogContentDTO content(String name) {
        return new CatalogContentDTO(
                new LearningContentDTO(
                        name, "What it is about.", "A page.", List.of(), null, null, LearningSource.PAGE, null, null),
                null,
                null,
                List.of());
    }
}
