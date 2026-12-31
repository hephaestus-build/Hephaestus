package de.tum.cit.aet.hephaestus.work.evidence.pin.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.evidence.ItemsErased;
import de.tum.cit.aet.hephaestus.work.item.ItemRepository;
import de.tum.cit.aet.hephaestus.work.spi.ItemErasure.Reason;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.assertj.core.api.recursive.comparison.RecursiveComparisonConfiguration;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class DocumentLooksErasureTest {
    private static final Instant STORED = Instant.parse("2026-01-01T00:00:00Z");
    private static final Instant ERASED = Instant.parse("2026-02-01T00:00:00Z");
    private final WorkspaceConnectionRef outline = new WorkspaceConnectionRef(IntegrationKind.OUTLINE, 11, null, 7);
    private final ItemIndexService items = mock(ItemIndexService.class);
    private final ItemRepository stored = mock(ItemRepository.class);
    private final List<Object> events = new ArrayList<>();
    private final DocumentLooksErasure erasure = new DocumentLooksErasure(items, stored, events::add);

    @Test
    void shouldNameADocumentThatIsGoneAndNotOneThatIsTooOld() {
        when(items.documentImports(outline, List.of(3L))).thenReturn(List.of(41L));
        when(stored.firstStored(11, new Long[] {41L})).thenReturn(STORED);

        erasure.eraseDocuments(outline, List.of(3L), Reason.TOO_OLD);
        assertThat(events).isEmpty();

        erasure.eraseDocuments(outline, List.of(3L), Reason.DELETED_AT_TOOL);
        erasure.eraseDocuments(outline, List.of(3L), Reason.REMOVED_HERE);
        assertErased(gone(Set.of(41L), null), gone(Set.of(41L), null));
    }

    @Test
    void shouldNameNoRowThatNeverBecameAnItem() {
        when(items.documentImports(any(), any())).thenReturn(List.of());
        when(items.imports(outline)).thenReturn(List.of());
        erasure.eraseDocuments(outline, List.of(3L), Reason.DELETED_AT_TOOL);
        erasure.erase(outline);
        erasure.repeatOutside(outline, ERASED);
        assertThat(events).isEmpty();
    }

    /** After a restore the sessions can be older than the database, which has no document left to erase. */
    @Test
    void shouldNameTheDocumentsOfAnEndedConnectionAndRepeatThemWithTheTimeOfTheEnd() {
        when(items.imports(outline)).thenReturn(List.of(41L, 42L));
        when(stored.firstStored(11, new Long[] {41L, 42L}))
                .thenReturn(STORED)
                .thenReturn(STORED)
                .thenReturn(ERASED);
        var both = Set.of(41L, 42L);
        erasure.erase(outline);
        assertErased(gone(both, null));

        erasure.repeatOutside(outline, ERASED);
        var repeated = gone(both, Instant.parse("2026-02-01T00:05:00Z"));
        assertErased(gone(both, null), repeated);
        // The first of them came after the end, so a later connection brought them.
        erasure.repeatOutside(outline, ERASED);
        assertErased(gone(both, null), repeated);
    }

    private static ItemsErased gone(Set<Long> items, @Nullable Instant to) {
        return new ItemsErased(UUID.randomUUID(), 11, items, STORED, to);
    }

    private void assertErased(ItemsErased... expected) {
        assertThat(events)
                .usingRecursiveFieldByFieldElementComparator(RecursiveComparisonConfiguration.builder()
                        .withIgnoredFields("id")
                        .build())
                .containsExactly((Object[]) expected);
    }
}
