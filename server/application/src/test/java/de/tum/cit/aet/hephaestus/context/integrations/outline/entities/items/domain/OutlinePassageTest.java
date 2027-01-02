package de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import org.junit.jupiter.api.Test;

class OutlinePassageTest extends BaseUnitTest {
    @Test
    void includesOnlyTheAdjacentTextOnTheSameLine() {
        var match = OutlinePassage.locate("Before\nA short passage here.\nAfter", "passage");
        assertThat(match).contains(new OutlinePassage("passage", "A short ", " here."));
        assertThat(match.orElseThrow().toString()).doesNotContain("passage", "short", "here");
        assertThat(OutlinePassage.locate("entire", "entire")).contains(new OutlinePassage("entire", "", ""));
    }

    @Test
    void keepsWholeCharactersAtBothEndsOfTheContext() {
        String context = "🦊".repeat(32);
        assertThat(OutlinePassage.locate("X" + context + "here" + context + "Y", "here"))
                .contains(new OutlinePassage("here", context, context));
    }

    @Test
    void neverChoosesBetweenOverlappingOrRepeatedMatches() {
        assertThat(OutlinePassage.locate("aaa", "aa")).isEmpty();
        assertThat(OutlinePassage.locate("same\nsame", "same")).isEmpty();
        assertThat(OutlinePassage.locate("new passage", "old")).isEmpty();
        assertThat(OutlinePassage.locate(null, "old")).isEmpty();
        assertThat(OutlinePassage.locate("current", null)).isEmpty();
        assertThat(OutlinePassage.locate("a b", " ")).isEmpty();
    }
}
