package de.tum.cit.aet.hephaestus.reviews.runs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.entities.items.SourceKind;
import de.tum.cit.aet.hephaestus.context.entities.items.evidence.SourceSections;
import de.tum.cit.aet.hephaestus.learning.catalog.ShippedCatalogFixture;
import de.tum.cit.aet.hephaestus.learning.contract.ReadNeed;
import de.tum.cit.aet.hephaestus.reviews.workflows.spi.PinnedPractice;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.BeanUtils;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.type.filter.AssignableTypeFilter;

@Tag("unit")
class RunSectionsTest {
    private static final SourceKind DOCUMENT = new SourceKind("docs.document.core");
    private static final SourceKind COMMENTS = new SourceKind("scm.issue.comments");
    private static final SourceKind OTHER = new SourceKind("example.item.core");

    private final RunSections sections =
            new RunSections(List.of(() -> Map.of(DOCUMENT, "document"), () -> Map.of(COMMENTS, "discussion")));

    @Test
    void shouldRequireTheSectionThatTheOwnerOfEachSourceDeclares() {
        var practice = mock(PinnedPractice.class);
        when(practice.reads())
                .thenReturn(List.of(
                        new PinnedPractice.Read(DOCUMENT, ReadNeed.REQUIRED),
                        new PinnedPractice.Read(COMMENTS, ReadNeed.OPTIONAL),
                        new PinnedPractice.Read(OTHER, ReadNeed.REQUIRED)));

        assertThat(sections.required(practice)).containsExactly("document", "record");
    }

    @Test
    void shouldRequireTheRestOfASourceOnlyWhenThePracticeNeedsItComplete() {
        var split = new RunSections(List.of(new SourceSections() {
            @Override
            public Map<SourceKind, String> sections() {
                return Map.of();
            }

            @Override
            public Map<SourceKind, String> rest() {
                return Map.of(OTHER, "commits");
            }
        }));
        var practice = mock(PinnedPractice.class);
        when(practice.reads())
                .thenReturn(List.of(new PinnedPractice.Read(OTHER, ReadNeed.COMPLETE)))
                .thenReturn(List.of(new PinnedPractice.Read(OTHER, ReadNeed.REQUIRED)));

        assertThat(split.required(practice)).containsExactly("record", "commits");
        assertThat(split.required(practice)).containsExactly("record");
        assertThat(split.holds(OTHER, "commits")).isTrue();
    }

    /** A result is refused when its workflow left out a section that the practice needs. */
    @Test
    void shouldNeedOnlySectionsThatTheWorkflowOfAShippedPracticeReads() throws Exception {
        var scanner = new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter(new AssignableTypeFilter(SourceSections.class));
        var owners = new ArrayList<SourceSections>();
        for (var owner : scanner.findCandidateComponents("de.tum.cit.aet.hephaestus.context"))
            owners.add((SourceSections) BeanUtils.instantiateClass(Class.forName(owner.getBeanClassName())));
        var shipped = new RunSections(owners);
        var missing = new TreeMap<String, List<String>>();
        int own = 0;
        for (var entry : ShippedCatalogFixture.LOADER.catalog().practices()) {
            var workflow = Path.of("../../runtime/src/reviews/workflows/catalog/workflows/" + entry.slug() + ".ts");
            if (!Files.exists(workflow)) continue;
            own++;
            var inputs = Pattern.compile("(?s)\\binputs: \\[(.*?)]").matcher(Files.readString(workflow));
            assertThat(inputs.find()).as(entry.slug()).isTrue();
            var practice = mock(PinnedPractice.class);
            when(practice.reads())
                    .thenReturn(entry.definition().definition().reads().sources().stream()
                            .map(read -> new PinnedPractice.Read(read.source(), read.need()))
                            .toList());
            var left = shipped.required(practice).stream()
                    .filter(section -> !inputs.group(1).contains('"' + section + '"'))
                    .toList();
            if (!left.isEmpty()) missing.put(entry.slug(), left);
        }
        assertThat(own).isPositive();
        assertThat(missing).isEmpty();
    }
}
