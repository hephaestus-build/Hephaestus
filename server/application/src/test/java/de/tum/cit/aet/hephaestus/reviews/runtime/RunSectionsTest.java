package de.tum.cit.aet.hephaestus.reviews.runtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.practices.contract.ReadNeed;
import de.tum.cit.aet.hephaestus.reviews.spi.PinnedPractice;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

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
}
