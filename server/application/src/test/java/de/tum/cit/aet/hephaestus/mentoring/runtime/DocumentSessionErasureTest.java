package de.tum.cit.aet.hephaestus.mentoring.runtime;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.spi.ItemErasure.Reason;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class DocumentSessionErasureTest {
    private static final Instant STORED = Instant.parse("2026-01-01T00:00:00Z");
    private static final Instant ERASED = Instant.parse("2026-02-01T00:00:00Z");
    private final WorkspaceConnectionRef outline = new WorkspaceConnectionRef(IntegrationKind.OUTLINE, 11, null, 7);
    private final ItemIndexService items = mock(ItemIndexService.class);
    private final ToolDisconnects sessions = mock(ToolDisconnects.class);
    private final DocumentSessionErasure erasure = new DocumentSessionErasure(items, sessions);

    @Test
    void shouldTellTheSessionsOfADocumentThatIsGoneAndNotOfOneThatIsTooOld() {
        when(items.documentImports(outline, List.of(3L))).thenReturn(List.of(41L));
        when(items.firstStored(11, List.of(41L))).thenReturn(STORED);

        erasure.eraseDocuments(outline, List.of(3L), Reason.TOO_OLD);
        verifyNoInteractions(sessions);

        erasure.eraseDocuments(outline, List.of(3L), Reason.DELETED_AT_TOOL);
        erasure.eraseDocuments(outline, List.of(3L), Reason.REMOVED_HERE);
        verify(sessions, times(2)).forgetItems(11, Set.of(41L), STORED);
    }

    @Test
    void shouldTellNobodyOfARowThatNeverBecameAnItem() {
        when(items.documentImports(any(), any())).thenReturn(List.of());
        when(items.imports(outline)).thenReturn(List.of());
        erasure.eraseDocuments(outline, List.of(3L), Reason.DELETED_AT_TOOL);
        erasure.erase(outline);
        erasure.repeatOutside(outline, ERASED);
        verifyNoInteractions(sessions);
    }

    /** After a restore the sessions can be older than the database, which has no document left to erase. */
    @Test
    void shouldTellTheSessionsOfAnEndedConnectionAndRepeatItWithItsTime() {
        when(items.imports(outline)).thenReturn(List.of(41L, 42L));
        when(items.firstStored(11, List.of(41L, 42L)))
                .thenReturn(STORED)
                .thenReturn(STORED)
                .thenReturn(ERASED);
        erasure.erase(outline);
        verify(sessions).forgetItems(11, Set.of(41L, 42L), STORED);

        erasure.repeatOutside(outline, ERASED);
        verify(sessions).forgetItems(11, Set.of(41L, 42L), STORED, Instant.parse("2026-02-01T00:05:00Z"));
        erasure.repeatOutside(outline, ERASED);
        verifyNoMoreInteractions(sessions);
    }
}
