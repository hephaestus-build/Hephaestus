package de.tum.cit.aet.hephaestus.context.entities.events;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.FoundBy;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemEventChange;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemEventChange.Side;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemEventInput;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemEventInput.Part;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemEventName;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

class ItemEventGrammarTest extends BaseUnitTest {
    @ParameterizedTest
    @EnumSource(
            value = FoundBy.class,
            names = {"REQUEST", "BACKFILL", "SCHEDULE"})
    void shouldRejectSyntheticOriginsForANewItemEvent(FoundBy origin) {
        assertThatThrownBy(() -> new ItemEventInput(
                        1,
                        2,
                        new ItemEventName("github.issue.updated"),
                        "known-version",
                        Instant.EPOCH,
                        origin,
                        null,
                        null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void shouldRejectAdditionalKindSegments() {
        assertThatThrownBy(() -> new ItemKind("github.pull_request.extra"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void shouldRejectMissingEventSegment() {
        assertThatThrownBy(() -> new ItemEventName("github.pull_request")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void shouldRejectBlankOrOversizedVersion() {
        assertThatThrownBy(() -> new ItemVersion(" ", null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ItemVersion("a".repeat(1025), null)).isInstanceOf(IllegalArgumentException.class);
    }

    @ParameterizedTest
    @CsvSource({"Review, 77", "review.a.b, 77", "'', 77", "review, ' '"})
    void shouldRejectAnInvalidPart(String type, String key) {
        assertThatThrownBy(() -> new Part(type, key)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void shouldCountTheBytesOfAPartKey() {
        assertThat(new Part("slack.canvas", "ü".repeat(512)).key()).hasSize(512);
        assertThatThrownBy(() -> new Part("review", "ü".repeat(513))).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void shouldLeaveOutAValueThatIsTooLongOrCannotBeStored() {
        assertThat(ItemEventChange.value("label", Side.NEW, "ü".repeat(512)).value())
                .hasSize(512);
        assertThat(ItemEventChange.value("label", Side.NEW, "ü".repeat(513)))
                .isEqualTo(ItemEventChange.unknown("label", Side.NEW));
        assertThat(ItemEventChange.value("label", Side.NEW, "a\0b"))
                .isEqualTo(ItemEventChange.unknown("label", Side.NEW));
    }

    @Test
    void shouldRejectAnInvalidChange() {
        assertThatThrownBy(() -> ItemEventChange.unknown("Review State", Side.OLD))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ItemEventChange("assignee", Side.NEW, "octocat", 7L, null))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
