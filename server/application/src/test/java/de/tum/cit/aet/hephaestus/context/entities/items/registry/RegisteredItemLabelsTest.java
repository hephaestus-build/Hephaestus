package de.tum.cit.aet.hephaestus.context.entities.items.registry;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

import de.tum.cit.aet.hephaestus.context.connections.integrations.PartReads;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemLabel;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ModelItemLabels;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.WorkPins;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class RegisteredItemLabelsTest extends BaseUnitTest {
    private static final ItemKind KIND = new ItemKind("github.issue");
    private static final ItemRef ITEM = new ItemRef(1, 2, KIND, null);

    @Test
    void rejectsForeignWorkspaceItemsBeforeConsultingAnAdapter() {
        StoredWorkReads sources = mock(StoredWorkReads.class);
        assertThatThrownBy(() -> new RegisteredItemLabels(sources).labels(9, List.of(ITEM)))
                .isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(sources);
    }

    @Test
    void rejectsAnotherConnectionBeforeReadingAnyLabel() {
        var sources = mock(StoredWorkReads.class);
        PartReads<?> reader = mock();
        when(reader.connectionId()).thenReturn(4L);
        var refs = List.of(new ItemRef(1, 2, KIND, 4L), new ItemRef(1, 3, KIND, 5L));
        assertThatThrownBy(() -> new RegisteredItemLabels(sources).modelLabels(reader, refs))
                .isInstanceOf(SecurityException.class);
        verifyNoInteractions(sources);
    }

    @Test
    void keepsMissingLabelsAbsent() {
        WorkPins source = mock(WorkPins.class);
        StoredWorkReads sources = registry(source);
        when(source.labels(eq(1L), anyCollection())).thenReturn(Map.of());
        assertThat(new RegisteredItemLabels(sources).labels(1, List.of(ITEM))).isEmpty();
    }

    @Test
    void rejectsAnAdaptersUnrequestedLabel() {
        WorkPins source = mock(WorkPins.class);
        StoredWorkReads sources = registry(source);
        when(source.labels(eq(1L), anyCollection()))
                .thenReturn(Map.of(99L, new ItemLabel(99, "Other", "Other", "issue", null, null, null, null)));
        assertThatThrownBy(() -> new RegisteredItemLabels(sources).labels(1, List.of(ITEM)))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void shouldGiveAModelTheLabelsWithoutTheWordsThatTheSourceLeavesOut() {
        var titled = new ItemLabel(2, "#7", "A refuser's title", "issue", 7, null, null, null);
        WorkPins source = mock(WorkPins.class, withSettings().extraInterfaces(ModelItemLabels.class));
        when(source.labels(eq(1L), anyCollection())).thenReturn(Map.of(2L, titled));
        when(((ModelItemLabels) source).modelLabels(eq(1L), anyCollection()))
                .thenReturn(Map.of(2L, titled.withoutTitle()));
        var labels = new RegisteredItemLabels(registry(source));

        assertThat(labels.modelLabels(1, List.of(ITEM))).containsExactly(Map.entry(2L, titled.withoutTitle()));
        assertThat(labels.labels(1, List.of(ITEM))).containsExactly(Map.entry(2L, titled));
    }

    @Test
    void shouldGiveAModelTheLabelsOfASourceThatLeavesNoWordsOut() {
        var titled = new ItemLabel(2, "Document", "Document", "document", null, null, null, null);
        WorkPins source = mock(WorkPins.class);
        when(source.labels(eq(1L), anyCollection())).thenReturn(Map.of(2L, titled));

        assertThat(new RegisteredItemLabels(registry(source)).modelLabels(1, List.of(ITEM)))
                .containsExactly(Map.entry(2L, titled));
    }

    @Test
    void shouldLeaveLabelsAbsentWhenNoAdapterSupportsStoredHistory() {
        var labels = new RegisteredItemLabels(mock(StoredWorkReads.class));
        assertThat(labels.labels(1, List.of(ITEM))).isEmpty();
    }

    private StoredWorkReads registry(WorkPins source) {
        StoredWorkReads stored = mock();
        when(stored.pins(ITEM)).thenReturn(Optional.of(source));
        return stored;
    }
}
