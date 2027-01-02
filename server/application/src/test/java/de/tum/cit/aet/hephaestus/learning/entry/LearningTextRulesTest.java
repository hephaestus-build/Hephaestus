package de.tum.cit.aet.hephaestus.learning.entry;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.learning.LearningSource;
import de.tum.cit.aet.hephaestus.learning.LearningType;
import de.tum.cit.aet.hephaestus.learning.entry.dto.LearningContentDTO;
import de.tum.cit.aet.hephaestus.learning.entry.dto.LearningPictureDTO;
import de.tum.cit.aet.hephaestus.learning.entry.dto.LearningPlaceDTO;
import java.util.List;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;

@Tag("unit")
class LearningTextRulesTest {
    private static final LearningPictureDTO PICTURE = new LearningPictureDTO(
            "a-test.svg", "<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 1 1\"><title>A test</title></svg>");

    @Test
    void shouldAcceptAPageWithADescribedPictureAndAWebLink() {
        assertThatCode(() -> publish(
                        LearningType.PRACTICE,
                        "Short.",
                        "![A `green` test](a-test.svg) See [more](https://example.org/tests).",
                        PICTURE))
                .doesNotThrowAnyException();
    }

    @Test
    void shouldAcceptACompetencyWithoutAPageButNoOtherEntry() {
        assertThatCode(() -> publish(LearningType.COMPETENCY, "Short.", null)).doesNotThrowAnyException();
        assertThatThrownBy(() -> publish(LearningType.PRACTICE, "Short.", null)).hasMessageContaining("Write the page");
        assertThatThrownBy(() -> publish(LearningType.COMPETENCY, "Short.", null, PICTURE))
                .hasMessageContaining("no page to show the pictures");
        assertThatThrownBy(() -> publish(LearningType.COMPETENCY, " ", null)).hasMessageContaining("Write the summary");
    }

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "![](a-test.svg)                         | Describe the picture a-test.svg",
                "![A test](a-test.svg) ![B](b.svg)       | it has no such picture",
                "![A test](https://example.org/test.svg) | it has no such picture",
                "No picture at all.                      | never shows the picture a-test.svg",
                "![A test](a-test.svg) [x](javascript:x) | Link only to web pages",
                "![A test](a-test.svg) [x](/settings)    | Link only to web pages",
                "![A test](a-test.svg) <b>x</b>          | uses HTML",
            })
    void shouldRefuseAPage(String page, String reason) {
        assertThatThrownBy(() -> publish(LearningType.PRACTICE, "Short.", page, PICTURE))
                .hasMessageContaining(reason);
    }

    @Test
    void shouldLetADraftBeUnfinishedButRefuseItsBadPictures() {
        assertThatCode(() -> LearningTextRules.checkDraft(
                        LearningType.PRACTICE, content(LearningType.PRACTICE, "", "<b>Later</b>", PICTURE)))
                .doesNotThrowAnyException();
        assertThatThrownBy(() -> LearningTextRules.checkDraft(
                        LearningType.PRACTICE, content(LearningType.PRACTICE, "", null, PICTURE, PICTURE)))
                .hasMessageContaining("Two pictures have the name a-test.svg");
        assertThatThrownBy(
                        () -> LearningTextRules.checkDraft(
                                LearningType.PRACTICE,
                                content(
                                        LearningType.PRACTICE,
                                        "",
                                        null,
                                        new LearningPictureDTO(
                                                "bad.svg",
                                                "<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 1 1\"><script/></svg>"))))
                .hasMessageContaining("bad.svg");
    }

    private static void publish(
            LearningType type, String summary, @Nullable String page, LearningPictureDTO... pictures) {
        LearningTextRules.checkPublished(type, content(type, summary, page, pictures));
    }

    private static LearningContentDTO content(
            LearningType type, String summary, @Nullable String page, LearningPictureDTO... pictures) {
        var source = type == LearningType.PRACTICE ? LearningSource.PAGE : null;
        return new LearningContentDTO("Small tests", summary, page, List.of(pictures), null, null, source, null, null);
    }

    static Stream<Arguments> fields() {
        var place = new LearningPlaceDTO("7", "file", "a.md");
        return Stream.of(
                Arguments.of(LearningType.ACTIVITY, null, null, null, null, null, "how someone notices"),
                Arguments.of(LearningType.ACTIVITY, null, "Done.", LearningSource.PAGE, null, null, "Only a resource"),
                Arguments.of(LearningType.GUIDE, "How.", "Done.", LearningSource.PAGE, null, null, "Only an activity"),
                Arguments.of(LearningType.GUIDE, "How.", null, null, null, null, "where the words of the resource are"),
                Arguments.of(LearningType.GUIDE, null, null, LearningSource.WEB, null, null, "Write the web address"),
                Arguments.of(
                        LearningType.GUIDE,
                        null,
                        null,
                        LearningSource.WEB,
                        "http://example.org",
                        null,
                        "starts with https"),
                Arguments.of(
                        LearningType.GUIDE,
                        null,
                        null,
                        LearningSource.WEB,
                        "https://a@example.org",
                        null,
                        "starts with https"),
                Arguments.of(
                        LearningType.GUIDE,
                        "How.",
                        null,
                        LearningSource.WEB,
                        "https://example.org",
                        null,
                        "has one source"),
                Arguments.of(LearningType.EXAMPLE, null, null, LearningSource.ITEM, null, null, "Choose the item"),
                Arguments.of(LearningType.EXAMPLE, "How.", null, LearningSource.PAGE, null, place, "has one source"),
                Arguments.of(
                        LearningType.EXAMPLE,
                        null,
                        null,
                        LearningSource.ITEM,
                        null,
                        new LearningPlaceDTO("7", null, "a.md"),
                        "what kind of part"),
                Arguments.of(
                        LearningType.PRACTICE,
                        null,
                        null,
                        LearningSource.WEB,
                        "https://example.org",
                        null,
                        "practice here"));
    }

    @ParameterizedTest
    @MethodSource("fields")
    void shouldRefuseAFieldThatTheTypeOrTheSourceDoesNotHave(
            LearningType type,
            @Nullable String page,
            @Nullable String doneWhen,
            @Nullable LearningSource source,
            @Nullable String webAddress,
            @Nullable LearningPlaceDTO place,
            String reason) {
        var content =
                new LearningContentDTO("A name", "Short.", page, List.of(), doneWhen, null, source, webAddress, place);

        assertThatThrownBy(() -> LearningTextRules.checkPublished(type, content))
                .hasMessageContaining(reason);
    }
}
