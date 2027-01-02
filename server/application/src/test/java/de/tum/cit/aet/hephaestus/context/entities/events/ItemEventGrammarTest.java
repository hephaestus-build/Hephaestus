package de.tum.cit.aet.hephaestus.context.entities.events;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.context.connections.integrations.EventType;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.FoundBy;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemEventChange;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemEventChange.Side;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemEventInput;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemEventInput.Part;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;

class ItemEventGrammarTest extends BaseUnitTest {
    @ParameterizedTest
    @EnumSource(
            value = FoundBy.class,
            names = {"REQUEST", "BACKFILL", "SCHEDULE"})
    void shouldRejectSyntheticOriginsForANewItemEvent(FoundBy origin) {
        assertThatThrownBy(() -> new ItemEventInput(
                        1, 2, EventType.NEW_VERSION, "known-version", Instant.EPOCH, origin, null, null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void shouldRejectAdditionalKindSegments() {
        assertThatThrownBy(() -> new ItemKind("github.pull_request.extra"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"opened", "github.auto_merge_enabled", "hephaestus.carried"})
    void shouldReadACommonNameAndTheNameOfOneTool(String name) {
        assertThat(EventType.of(name).wire()).isEqualTo(name);
    }

    /** A common name that nobody knows is a mistake. An unknown event of a tool is not. */
    @ParameterizedTest
    @ValueSource(strings = {"synchronized", "github.pull_request.opened", "Opened", ""})
    void shouldRejectAnUnknownCommonNameAndAKindInTheName(String name) {
        assertThat(EventType.find(name)).isEmpty();
        assertThatThrownBy(() -> EventType.of(name)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void shouldStoreAnEventAsItsNameAlone() {
        var json = JsonMapper.shared();
        assertThat(json.writeValueAsString(EventType.MERGED)).isEqualTo("\"merged\"");
        assertThat(json.readValue("\"merged\"", EventType.class)).isEqualTo(EventType.MERGED);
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
