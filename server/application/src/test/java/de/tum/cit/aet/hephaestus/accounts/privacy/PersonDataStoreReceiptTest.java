package de.tum.cit.aet.hephaestus.accounts.privacy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.StillMatchingJdbcPersonDataStore;
import java.time.Instant;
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
    private static final Map<String, PersonDataStoreReceipt> RECEIPT =
            Map.of("step", new PersonDataStoreReceipt(1, Instant.EPOCH, null));

    @Test
    void shouldEraseTheWholeSelectionOfAStepWithoutAReceipt() {
        var selection = new PersonDataSelection(List.of(EARLIER));

        assertThat(PersonDataStoreReceipt.stillErases(store(true), Map.of(), selection))
                .isEqualTo(selection);
    }

    @Test
    void shouldEraseTheWholeSelectionOfALiveStepWithAReceipt() {
        var selection = new PersonDataSelection(List.of(EARLIER));

        assertThat(PersonDataStoreReceipt.stillErases(store(false), RECEIPT, selection))
                .isEqualTo(selection);
    }

    @Test
    void shouldEraseNothingForAFixedStepWithAReceiptAndNoAddedRows() {
        var selection = new PersonDataSelection(List.of(EARLIER));

        assertThat(PersonDataStoreReceipt.stillErases(store(true), RECEIPT, selection))
                .isNull();
    }

    @Test
    void shouldEraseOnlyTheRowsThatAResumeAddedAfterTheStepRan() {
        var selection = new PersonDataSelection(List.of(EARLIER, ADDED), null, List.of(ADDED), 1);

        assertThat(PersonDataStoreReceipt.stillErases(store(true), Map.of(), selection))
                .isEqualTo(new PersonDataSelection(List.of(ADDED)));
    }

    /** A server of the previous release ignores the unerased rows and runs the step over the whole selection. */
    @Test
    void shouldEraseNothingWhenAReceiptCoversTheUnerasedRowsToo() {
        var selection = new PersonDataSelection(List.of(EARLIER, ADDED), null, List.of(ADDED), 1);

        assertThat(PersonDataStoreReceipt.stillErases(store(true), RECEIPT, selection))
                .isNull();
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
                        0,
                        true))
                .isInstanceOf(IllegalArgumentException.class);
    }

    /** An item text store re-applies its idempotent redaction on a later pass, so a restored row is erased again. */
    @Test
    void shouldEraseTheWholeSelectionAgainOfAStepThatReappliesOnRetry() {
        var selection = new PersonDataSelection(List.of(EARLIER, ADDED), null, List.of(ADDED), 1);
        var store = new StillMatchingJdbcPersonDataStore(
                mock(NamedParameterJdbcTemplate.class),
                mock(ObjectMapper.class),
                "step",
                "item",
                "t.author_id = ANY(:users)",
                "id,author_id",
                "id",
                "author_id=NULL",
                0,
                true);

        assertThat(PersonDataStoreReceipt.stillErases(store, RECEIPT, selection))
                .isEqualTo(selection);
    }

    private static PersonDataContributor store(boolean fixed) {
        var store = mock(PersonDataContributor.class);
        when(store.store()).thenReturn("step");
        when(store.selectionMustStayUnchanged()).thenReturn(fixed);
        return store;
    }
}
