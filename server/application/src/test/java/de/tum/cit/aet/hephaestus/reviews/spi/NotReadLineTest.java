package de.tum.cit.aet.hephaestus.reviews.spi;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.chat.item.ThreadItemDescriptor;
import de.tum.cit.aet.hephaestus.work.docs.item.DocumentItemDescriptor;
import de.tum.cit.aet.hephaestus.work.evidence.ClasspathSourceCatalogRegistry;
import de.tum.cit.aet.hephaestus.work.evidence.SourceCaptureState;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.FileItemDescriptor;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.IssueItemDescriptor;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.PullRequestItemDescriptor;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.PullRequestReviewItemDescriptor;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.RepositoryItemDescriptor;
import de.tum.cit.aet.hephaestus.work.spi.ItemDescriptor;
import de.tum.cit.aet.hephaestus.work.submission.adapter.CapturedBoardDescriptor;
import de.tum.cit.aet.hephaestus.work.submission.adapter.TeamBoardDescriptor;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.json.JsonMapper;

class NotReadLineTest extends BaseUnitTest {
    private static final String REFUSED = SourceCaptureState.Available.WORDS_LEFT_OUT;
    private static final List<String> DISCUSSION =
            List.of("DISCUSSION_NOT_READ_WHOLE", "NOTE_NOT_STORED", "INTERNAL_NOTE");

    /**
     * The codes that each source of the catalog gives for a reason other than a refusal. A source with none here reads
     * as a part of the work.
     */
    private static final Map<String, List<String>> ORDINARY = Map.ofEntries(
            Map.entry("scm.pull-request.core", List.of("RETAINED_TITLE_UNKNOWN", "RETAINED_BODY_UNKNOWN")),
            Map.entry("scm.pull-request.comments", DISCUSSION),
            Map.entry("scm.review-threads", DISCUSSION),
            Map.entry("scm.general-review-comments", DISCUSSION),
            Map.entry(
                    "scm.issue.comments",
                    List.of(
                            "DISCUSSION_NOT_READ_WHOLE",
                            "COMMENT_COUNT_UNKNOWN",
                            "COMMENTS_NOT_READ_WHOLE",
                            "NOTE_NOT_STORED",
                            "INTERNAL_NOTE")),
            Map.entry("scm.linked-work-items", List.of("LINKED_WORK_NOT_PROVEN_COMPLETE")),
            Map.entry("slack.conversation.thread", List.of("THREAD_NOT_STORED_WHOLE")),
            Map.entry("scm.issue.core", List.of()),
            Map.entry("scm.pull-request.checks", List.of()),
            Map.entry("scm.pull-request.diff", List.of()),
            Map.entry("scm.repository.tree", List.of()),
            Map.entry("docs.document.core", List.of()),
            Map.entry("design.work.elements", List.of()),
            Map.entry("team.work.elements", List.of()),
            Map.entry("team.work.supporting", List.of()));

    private static final List<ItemDescriptor> DESCRIPTORS = List.of(
            new PullRequestItemDescriptor(),
            new PullRequestReviewItemDescriptor(),
            new IssueItemDescriptor(),
            new FileItemDescriptor(),
            new RepositoryItemDescriptor(),
            new DocumentItemDescriptor(),
            new ThreadItemDescriptor(),
            new TeamBoardDescriptor(),
            new CapturedBoardDescriptor());

    private static Stream<Arguments> lines() {
        return Stream.of(
                Arguments.of(Map.of("a", List.of("HIDDEN", "IMAGE")), "Hidden layers and images were not read."),
                Arguments.of(Map.of("a", List.of()), "Part of the work was not read."),
                Arguments.of(Map.of("a", List.of("A_LATER_CODE")), "Part of the work was not read."),
                Arguments.of(
                        Map.of("a", List.of("IMAGE", "STAMP"), "b", List.of()),
                        "Images, stamps and other parts of the work were not read."),
                Arguments.of(Map.of("a", List.of("COMMENT_COUNT_UNKNOWN")), "Some messages may not have been read."),
                Arguments.of(
                        Map.of("a", List.of("COMMENT_COUNT_UNKNOWN"), "b", List.of("THREAD_NOT_STORED_WHOLE")),
                        "Some messages were not read."),
                Arguments.of(
                        Map.of("a", List.of("IMAGE", "LINKED_WORK_NOT_PROVEN_COMPLETE")),
                        "Images were not read. Some linked work may not have been read."));
    }

    @ParameterizedTest
    @MethodSource("lines")
    void shouldSayInPlainWordsWhatWasNotRead(Map<String, List<String>> partial, String line) {
        assertThat(NotReadLine.of(partial)).isEqualTo(line);
    }

    @Test
    void shouldSayNothingWhenNothingWasLeftOut() {
        assertThat(NotReadLine.of(Map.of())).isNull();
    }

    /** Each source of the catalog, with each kind of item that it can be captured for. */
    private static Stream<Arguments> sources() {
        return new ClasspathSourceCatalogRegistry(new JsonMapper(), Clock.systemUTC())
                .current().sources().stream()
                        .flatMap(source -> source.itemKinds().stream()
                                .map(item -> Arguments.of(item, source.kind().value())));
    }

    /** A new source has to state its ordinary codes above. */
    @ParameterizedTest
    @MethodSource("sources")
    void shouldNotShowThatAPersonRefusedAiProcessing(String item, String kind) {
        var ordinary =
                Objects.requireNonNull(ORDINARY.get(kind), () -> kind + " has no entry in the ordinary codes above");
        var gap = DESCRIPTORS.stream()
                .filter(descriptor -> descriptor.kind().value().equals(item))
                .findFirst()
                .orElseThrow()
                .evidence()
                .ordinaryGaps()
                .get(new SourceKind(kind));

        assertThat(line(kind, ReviewCaptureDecision.leftOutCodes(List.of(REFUSED), gap)))
                .as("a refusal alone reads as an ordinary gap of this source")
                .isIn(
                        ordinary.isEmpty()
                                ? List.of(line(kind, List.of()))
                                : ordinary.stream()
                                        .map(code -> line(kind, List.of(code)))
                                        .toList());
        for (var code : ordinary)
            assertThat(line(kind, ReviewCaptureDecision.leftOutCodes(List.of(code, REFUSED), gap)))
                    .as("a refusal beside %s", code)
                    .isEqualTo(line(kind, List.of(code)));
    }

    private static String line(String kind, List<String> codes) {
        return Objects.requireNonNull(NotReadLine.of(Map.of(kind, codes)));
    }
}
