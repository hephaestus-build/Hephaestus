package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Each case is one stored item with the number 5 and the ID 1005, compared with one complete list. */
class ListedItemsTest extends BaseUnitTest {

    @ParameterizedTest(name = "{0}")
    @CsvSource(textBlock = """
            the list names the visible item,          visible, 5, NOTHING
            the list does not name the visible item,  visible, 6, HIDE
            the list names the hidden item,           hidden,  5, SHOW
            the list does not name the hidden item,   hidden,  6, NOTHING
            """)
    void shouldDecideByTheListAndTheStoredItem(String situation, String state, int listedNumber, String expected) {
        var stored = new StoredItem(5, state.equals("visible") ? null : Instant.EPOCH);

        var changes = new ListedItems(Set.of(listedNumber)).changes(List.of(stored));

        assertThat(changes)
                .as(situation)
                .isEqualTo(new ListedItemChanges(
                        expected.equals("HIDE") ? List.of(5) : List.of(),
                        expected.equals("SHOW") ? List.of(5) : List.of()));
    }

    /** The list that hid the item started at 12:00:00. */
    @ParameterizedTest(name = "{0}")
    @CsvSource(textBlock = """
            a late event about an earlier change,        2026-01-01T11:59:59Z,     true
            a change at the time of the list,            2026-01-01T12:00:00Z,     true
            a change in the same second as the list,     2026-01-01T12:00:00.900Z, true
            an event without a time,                     ,                         true
            a change after the start of the list,        2026-01-01T12:00:01Z,     false
            """)
    void shouldShowAHiddenItemOnlyForAChangeAfterTheList(
            String situation, @Nullable Instant reportedAt, boolean hidden) {
        assertThat(ListedItems.keepsHidden(Instant.parse("2026-01-01T12:00:00Z"), reportedAt))
                .as(situation)
                .isEqualTo(hidden);
    }
}
