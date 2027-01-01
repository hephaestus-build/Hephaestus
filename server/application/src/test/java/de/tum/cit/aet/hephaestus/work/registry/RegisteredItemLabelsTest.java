package de.tum.cit.aet.hephaestus.work.registry;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

import de.tum.cit.aet.hephaestus.connections.integrations.ItemParts.Authorized;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemLabel;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemSource;
import de.tum.cit.aet.hephaestus.work.spi.ModelItemLabels;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class RegisteredItemLabelsTest extends BaseUnitTest {
    private static final ItemKind KIND = new ItemKind("github.issue");
    private static final ItemRef ITEM = new ItemRef(1, 2, KIND, null);

    @Test
    void rejectsForeignWorkspaceItemsBeforeConsultingAnAdapter() {
        ItemSourceRegistry sources = mock(ItemSourceRegistry.class);
        assertThatThrownBy(() -> new RegisteredItemLabels(sources).labels(9, List.of(ITEM)))
                .isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(sources);
    }

    @Test
    void rejectsAnotherConnectionBeforeReadingAnyLabel() {
        var sources = mock(ItemSourceRegistry.class);
        var reader = mock(Authorized.class);
        when(reader.connectionId()).thenReturn(4L);
        var refs = List.of(new ItemRef(1, 2, KIND, 4L), new ItemRef(1, 3, KIND, 5L));
        assertThatThrownBy(() -> new RegisteredItemLabels(sources).modelLabels(reader, refs))
                .isInstanceOf(SecurityException.class);
        verifyNoInteractions(sources);
    }

    @Test
    void keepsMissingLabelsAbsent() {
        ItemSource source = mock(ItemSource.class);
        ItemSourceRegistry sources = registry(source);
        when(source.labels(eq(1L), anyCollection())).thenReturn(Map.of());
        assertThat(new RegisteredItemLabels(sources).labels(1, List.of(ITEM))).isEmpty();
    }

    @Test
    void rejectsAnAdaptersUnrequestedLabel() {
        ItemSource source = mock(ItemSource.class);
        ItemSourceRegistry sources = registry(source);
        when(source.labels(eq(1L), anyCollection()))
                .thenReturn(Map.of(99L, new ItemLabel(99, "Other", "Other", "issue", null, null, null, null)));
        assertThatThrownBy(() -> new RegisteredItemLabels(sources).labels(1, List.of(ITEM)))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void shouldGiveAModelTheLabelsWithoutTheWordsThatTheSourceLeavesOut() {
        var titled = new ItemLabel(2, "#7", "A refuser's title", "issue", 7, null, null, null);
        ItemSource source = mock(ItemSource.class, withSettings().extraInterfaces(ModelItemLabels.class));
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
        ItemSource source = mock(ItemSource.class);
        when(source.labels(eq(1L), anyCollection())).thenReturn(Map.of(2L, titled));

        assertThat(new RegisteredItemLabels(registry(source)).modelLabels(1, List.of(ITEM)))
                .containsExactly(Map.entry(2L, titled));
    }

    @Test
    void shouldLeaveLabelsAbsentWhenNoAdapterSupportsStoredHistory() {
        var labels = new RegisteredItemLabels(new ItemSourceRegistry(List.of()));
        assertThat(labels.labels(1, List.of(ITEM))).isEmpty();
    }

    @Test
    void shouldRejectAmbiguousSourcesWhenReadingLabels() {
        var first = mock(ItemSource.class);
        var second = mock(ItemSource.class);
        when(first.supports(ITEM)).thenReturn(true);
        when(second.supports(ITEM)).thenReturn(true);
        var labels = new RegisteredItemLabels(new ItemSourceRegistry(List.of(first, second)));
        assertThatThrownBy(() -> labels.labels(1, List.of(ITEM))).isInstanceOf(ItemCaptureException.class);
    }

    private ItemSourceRegistry registry(ItemSource source) {
        when(source.supports(ITEM)).thenReturn(true);
        return new ItemSourceRegistry(List.of(source));
    }
}
