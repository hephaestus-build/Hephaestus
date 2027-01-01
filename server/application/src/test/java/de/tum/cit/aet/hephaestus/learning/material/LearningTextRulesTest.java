package de.tum.cit.aet.hephaestus.learning.material;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.learning.material.contract.LearningKind;
import de.tum.cit.aet.hephaestus.learning.material.dto.LearningContentDTO;
import de.tum.cit.aet.hephaestus.learning.material.dto.LearningPictureDTO;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

@Tag("unit")
class LearningTextRulesTest {
    private static final LearningPictureDTO PICTURE = new LearningPictureDTO(
            "a-test.svg", "<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 1 1\"><title>A test</title></svg>");

    @Test
    void shouldAcceptAPageWithADescribedPictureAndAWebLink() {
        assertThatCode(() -> publish(
                        LearningKind.PRACTICE,
                        "Short.",
                        "![A `green` test](a-test.svg) See [more](https://example.org/tests).",
                        PICTURE))
                .doesNotThrowAnyException();
    }

    @Test
    void shouldAcceptACompetencyWithoutAPageButNoOtherEntry() {
        assertThatCode(() -> publish(LearningKind.COMPETENCY, "Short.", null)).doesNotThrowAnyException();
        assertThatThrownBy(() -> publish(LearningKind.PRACTICE, "Short.", null)).hasMessageContaining("Write the page");
        assertThatThrownBy(() -> publish(LearningKind.COMPETENCY, "Short.", null, PICTURE))
                .hasMessageContaining("no page to show the pictures");
        assertThatThrownBy(() -> publish(LearningKind.COMPETENCY, " ", null)).hasMessageContaining("Write the summary");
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
        assertThatThrownBy(() -> publish(LearningKind.PRACTICE, "Short.", page, PICTURE))
                .hasMessageContaining(reason);
    }

    @Test
    void shouldLetADraftBeUnfinishedButRefuseItsBadPictures() {
        assertThatCode(() -> LearningTextRules.checkDraft(content("", "<b>Later</b>", PICTURE)))
                .doesNotThrowAnyException();
        assertThatThrownBy(() -> LearningTextRules.checkDraft(content("", null, PICTURE, PICTURE)))
                .hasMessageContaining("Two pictures have the name a-test.svg");
        assertThatThrownBy(() -> LearningTextRules.checkDraft(content(
                        "",
                        null,
                        new LearningPictureDTO(
                                "bad.svg",
                                "<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 1 1\"><script/></svg>"))))
                .hasMessageContaining("bad.svg");
    }

    private static void publish(
            LearningKind kind, String summary, @Nullable String page, LearningPictureDTO... pictures) {
        LearningTextRules.checkPublished(kind, content(summary, page, pictures));
    }

    private static LearningContentDTO content(String summary, @Nullable String page, LearningPictureDTO... pictures) {
        return new LearningContentDTO("Small tests", summary, page, List.of(pictures));
    }
}
