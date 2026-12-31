package de.tum.cit.aet.hephaestus.work.evidence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionDataErasure;
import de.tum.cit.aet.hephaestus.connections.connection.ErasureProgress;
import de.tum.cit.aet.hephaestus.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.work.api.ItemEventService;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.chat.item.ThreadEvents;
import de.tum.cit.aet.hephaestus.work.docs.item.DocumentEvents;
import de.tum.cit.aet.hephaestus.work.item.ItemRepository;
import de.tum.cit.aet.hephaestus.work.itemevent.ItemEventLedgerProperties;
import de.tum.cit.aet.hephaestus.work.itemevent.ItemEventRepository;
import de.tum.cit.aet.hephaestus.work.spi.ItemErasure.Reason;
import de.tum.cit.aet.hephaestus.work.spi.ItemEventInput;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;

@Tag("unit")
class SourceDependencyErasureTest {
    private final ItemIndexService items = mock();
    private final List<Object> events = new ArrayList<>();
    private final SourceDependencyErasure erasure = new SourceDependencyErasure(items, events::add);
    private final WorkspaceConnectionRef connection = new WorkspaceConnectionRef(IntegrationKind.OUTLINE, 1, null, 31);

    @Test
    void shouldRetireTheItemBeforeForgettingItsWordsAndIgnoreARetry() {
        var publisher = mock(ApplicationEventPublisher.class);
        var repository = mock(ItemRepository.class);
        var ledger = mock(ItemEventRepository.class);
        var clock = Clock.fixed(Instant.EPOCH, ZoneOffset.UTC);
        var service = new ItemEventService(
                ledger, repository, publisher, clock, mock(ItemEventLedgerProperties.class), mock(MeterRegistry.class));
        var index = new ItemIndexService(repository, mock(), service, clock, mock(), mock());
        when(repository.remove(1, 9, Instant.EPOCH)).thenReturn(true, false);

        assertThat(index.remove(1, 9, Instant.EPOCH)).isTrue();
        assertThat(index.remove(1, 9, Instant.EPOCH)).isFalse();
        var order = inOrder(publisher, ledger);
        order.verify(publisher).publishEvent(new SourceErased(1, SourceDependencies.item(1, 9)));
        order.verify(ledger).forgetItemEvidence(1, 9, ItemEventInput.REMOVED);
        verifyNoMoreInteractions(publisher, ledger);
    }

    @Test
    void shouldRequireTheOriginalConnectionToEraseAnAdapterLocalDocument() {
        var ids = List.of(101L);
        when(items.documentImports(connection, ids)).thenReturn(List.of(9L));
        assertThatThrownBy(() -> erasure.erase(1, DocumentEvents.DOCUMENT, ids, Reason.DELETED_AT_TOOL))
                .isInstanceOf(IllegalArgumentException.class);
        erasure.eraseDocuments(
                new WorkspaceConnectionRef(IntegrationKind.OUTLINE, 1, null, 32), ids, Reason.DELETED_AT_TOOL);
        assertThat(events).isEmpty();
        erasure.eraseDocuments(connection, ids, Reason.DELETED_AT_TOOL);
        assertThat(events).containsExactly(new SourceErased(1, SourceDependencies.item(1, 9)));
    }

    @Test
    void shouldRetireAllImportsOfAnExpiredThreadInThisWorkspace() {
        var thread = new ItemIndexService.Source(ThreadEvents.THREAD.value(), 101);
        when(items.idsOfSources(1, List.of(thread))).thenReturn(Map.of(10L, thread, 9L, thread));
        erasure.erase(1, ThreadEvents.THREAD, List.of(101L), Reason.TOO_OLD);
        assertThat(events)
                .containsExactly(
                        new SourceErased(1, SourceDependencies.item(1, 9)),
                        new SourceErased(1, SourceDependencies.item(1, 10)));
    }

    @Test
    void shouldNameTheDisconnectedImportEvenAfterTheMirrorIsGone() {
        assertThat(erasure.rows()).isEqualTo(ConnectionDataErasure.Rows.DERIVED);
        assertThat(erasure.covers(connection.kind())).isTrue();
        assertThat(erasure.covers(IntegrationKind.FIGMA)).isFalse();
        assertThat(erasure.erase(connection)).isEqualTo(ErasureProgress.DONE);
        assertThat(events)
                .containsExactly(new SourceErased(
                        1,
                        SourceDependencies.connection(1, 31, connection.kind().name())));
    }
}
