package de.tum.cit.aet.hephaestus.context.integrations.figma.entities.items.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;

class FigmaTextTest extends BaseUnitTest {
    @Test
    void shouldEndALineAtEveryLineBreakThatThePluginNormalizes() {
        assertThat(FigmaText.lines("a\nb\r\nc\rd\u000Be\ff\u0085g\u2028h\u2029i"))
                .containsExactly("a", "b", "c", "d", "e", "f", "g", "h", "i");
    }

    @Test
    void shouldReadEmptyTextAsNoLinesAndOnlyBreaksAsOneEmptyLineEach() {
        assertThat(FigmaText.lines("")).isEmpty();
        assertThat(FigmaText.lines("\n")).containsExactly("");
        assertThat(FigmaText.lines("\r\n\n")).containsExactly("", "");
        assertThat(FigmaText.lines("a\n")).containsExactly("a");
        assertThat(FigmaText.firstLine("")).isEmpty();
    }

    @Test
    void shouldReadALoneHalfOfASurrogatePairAsTheReplacementCharacterWhenThePairIsNotWhole() {
        assertThat(FigmaText.lines("a\uD800b\uDC00c\uD83D\uDE80\uD800"))
                .containsExactly("a\uFFFDb\uFFFDc\uD83D\uDE80\uFFFD");
    }

    @Test
    void shouldTrimWhatJavaScriptTrimsWhenTheTextHasOtherSpaceToo() {
        assertThat(FigmaText.jsTrim("\u00A0\u3000 \tGoal\uFEFF\u202F")).isEqualTo("Goal");
        assertThat(FigmaText.jsTrim("\u00A0")).isEmpty();
        assertThat(FigmaText.jsTrim("a b")).isEqualTo("a b");
    }

    @Test
    void shouldCutByCodePointsWhenTheTextIsLonger() {
        String rocket = "\uD83D\uDE80";
        assertThat(FigmaText.cut("x".repeat(38) + rocket + "tail", 40)).isEqualTo("x".repeat(38) + rocket + "…");
        assertThat(FigmaText.cut("short", 40)).isEqualTo("short");
    }

    @Test
    void shouldStayLinearWhenTheTextIsLarge() {
        String spaces = "x" + " ".repeat(1_000_000) + "y";
        String breaks = "\n".repeat(1_000_000);
        assertTimeoutPreemptively(Duration.ofSeconds(2), () -> {
            assertThat(FigmaText.jsTrim(spaces)).isEqualTo(spaces);
            assertThat(FigmaText.lines(breaks)).hasSize(1_000_000);
            assertThat(FigmaText.lines(spaces)).isEqualTo(List.of(spaces));
        });
    }
}
