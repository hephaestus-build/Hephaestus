package de.tum.cit.aet.hephaestus.accounts.privacy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner.Policy;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.StillMatchingJdbcPersonDataStore;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import tools.jackson.databind.ObjectMapper;

/**
 * What an erasure pass still erases with a store's step (#5258). The pass and the account export read it by this one
 * rule, so the export leaves out exactly what the pass will redact (#5668).
 */
@Tag("unit")
class PersonDataStoreReceiptTest {
    private static final PersonDataSelection.RowKey EARLIER = new PersonDataSelection.RowKey(Map.of("id", "1"));
    private static final PersonDataSelection.RowKey ADDED = new PersonDataSelection.RowKey(Map.of("id", "2"));
    private static final Policy STABLE = new Policy(true, false, false, false);
    private static final Policy LIVE = new Policy(false, false, false, false);

    @Test
    void shouldEraseTheWholeSelectionOfAStepWithoutAReceipt() {
        var selection = new PersonDataSelection(List.of(EARLIER));

        assertThat(STABLE.stillErases(selection, false)).isEqualTo(selection);
    }

    @Test
    void shouldEraseTheWholeSelectionOfALiveStepWithAReceipt() {
        var selection = new PersonDataSelection(List.of(EARLIER));

        assertThat(LIVE.stillErases(selection, true)).isEqualTo(selection);
    }

    @Test
    void shouldEraseNothingForAFixedStepWithAReceiptAndNoAddedRows() {
        var selection = new PersonDataSelection(List.of(EARLIER));

        assertThat(STABLE.stillErases(selection, true)).isNull();
    }

    @Test
    void shouldEraseOnlyTheRowsThatAResumeAddedAfterTheStepRan() {
        var selection = new PersonDataSelection(List.of(EARLIER, ADDED), null, List.of(ADDED), 1);

        assertThat(STABLE.stillErases(selection, false)).isEqualTo(new PersonDataSelection(List.of(ADDED)));
    }

    /** A server of the previous release ignores the unerased rows and runs the step over the whole selection. */
    @Test
    void shouldEraseNothingWhenAReceiptCoversTheUnerasedRowsToo() {
        var selection = new PersonDataSelection(List.of(EARLIER, ADDED), null, List.of(ADDED), 1);

        assertThat(STABLE.stillErases(selection, true)).isNull();
    }

    /** Only a redaction can run again: a store that deletes its rows would change its count on a later pass. */
    @Test
    void shouldRefuseAStoreThatReappliesADelete() {
        assertThatThrownBy(() -> new StillMatchingJdbcPersonDataStore(
                        mock(NamedParameterJdbcTemplate.class),
                        mock(ObjectMapper.class),
                        "step",
                        "item",
                        "t.author_id = ANY(:users)",
                        "id,author_id",
                        "id",
                        "",
                        true))
                .isInstanceOf(IllegalArgumentException.class);
    }

    /** An item text store re-applies its idempotent redaction on a later pass, so a restored row is erased again. */
    @Test
    void shouldEraseTheWholeSelectionAgainOfAStepThatReappliesOnRetry() {
        var selection = new PersonDataSelection(List.of(EARLIER, ADDED), null, List.of(ADDED), 1);

        var policy = new Policy(true, true, false, false);
        assertThat(policy.stillErases(selection, true)).isEqualTo(selection);
        assertThat(policy.stillErases(selection, false)).isEqualTo(selection);
    }
}
