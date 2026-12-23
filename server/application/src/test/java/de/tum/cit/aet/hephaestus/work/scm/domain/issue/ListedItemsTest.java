package de.tum.cit.aet.hephaestus.work.scm.domain.issue;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Each case is one stored item with the number 5 and the ID 1005, compared with one complete list. */
class ListedItemsTest extends BaseUnitTest {

    @ParameterizedTest(name = "{0}")
    @CsvSource(textBlock = """
            the list names the visible item,                      visible,      5, 1005, NOTHING
            the list names it as confidential,                    visible,      5, 7777, NOTHING
            the list does not name the visible item,              visible,      6, 1006, HIDE
            the list names the hidden item,                       hidden,       5, 1005, SHOW
            the list names the hidden item at a new number,       hidden,       8, 1005, SHOW
            a new item has the number of the hidden one,          hidden,       5, 7777, NOTHING
            the list does not name the hidden item,               hidden,       6, 1006, NOTHING
            the list names an item that is stored confidential,   confidential, 5, 1005, NOTHING
            """)
    void shouldDecideByTheListAndTheStoredItem(
            String situation, String state, int listedNumber, long listedId, String expected) {
        var stored =
                new StoredItem(5, 1005L, state.equals("visible") ? null : Instant.EPOCH, state.equals("confidential"));

        var changes = new ListedItems(Set.of(listedNumber), Set.of(listedId)).changes(List.of(stored));

        assertThat(changes)
                .as(situation)
                .isEqualTo(new ListedItems.Changes(
                        expected.equals("HIDE") ? List.of(5) : List.of(),
                        expected.equals("SHOW") ? List.of(1005L) : List.of()));
    }
}
