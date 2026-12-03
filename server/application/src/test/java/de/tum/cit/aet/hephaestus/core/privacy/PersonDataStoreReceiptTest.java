package de.tum.cit.aet.hephaestus.core.privacy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataSelection;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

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

    private static PersonDataContributor store(boolean fixed) {
        var store = mock(PersonDataContributor.class);
        when(store.store()).thenReturn("step");
        when(store.selectionMustStayUnchanged()).thenReturn(fixed);
        return store;
    }
}
