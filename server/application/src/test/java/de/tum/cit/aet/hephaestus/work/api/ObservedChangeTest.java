package de.tum.cit.aet.hephaestus.work.api;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.work.item.Item;
import de.tum.cit.aet.hephaestus.work.item.ItemRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemService;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmVersion;
import de.tum.cit.aet.hephaestus.work.spi.FoundBy;
import de.tum.cit.aet.hephaestus.work.spi.ItemEventInput;
import de.tum.cit.aet.hephaestus.work.spi.ItemEventName;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

@Tag("unit")
class ObservedChangeTest {
    @Test
    void usesTheSameRevisionAsSyncAndRejectsAnOlderHead() {
        var items = mock(ItemRepository.class);
        var events = mock(ItemEventService.class);
        var reader = mock(ScmItemService.class);
        var index = new ItemIndexService(items, events, new ObjectProvider<ScmItemService>() {
            @Override
            public ScmItemService getObject() {
                return reader;
            }
        });
        var item = mock(Item.class);
        var kind = new ItemKind(ItemKind.GITHUB_PULL_REQUEST);
        when(item.getId()).thenReturn(3L);
        when(item.getWorkspaceId()).thenReturn(1L);
        when(item.getActingConnectionId()).thenReturn(2L);
        when(item.getKind()).thenReturn(kind);
        when(items.lockByIdAndWorkspaceId(3L, 1L)).thenReturn(Optional.of(item));
        var ref = new ItemRef(1, 3, kind, 2L);
        var head = "a".repeat(40);
        var revision = ScmVersion.pullRequest("b".repeat(40), head, "Title", "Body");
        var name = new ItemEventName("github.pull_request.opened");
        when(reader.currentVersion(ref)).thenReturn(Optional.of(revision));
        when(reader.retain(ref, revision, FoundBy.WEBHOOK)).thenReturn("{}");
        for (String seen : List.of("c".repeat(40), head))
            index.recordObservation(
                    new Receiver(1, 2),
                    new ItemEventInput(
                            1,
                            3,
                            name,
                            seen,
                            null,
                            Instant.EPOCH,
                            FoundBy.WEBHOOK,
                            null,
                            null,
                            null,
                            "delivery",
                            null));
        verify(events)
                .record(new ItemEventInput(
                        1,
                        3,
                        name,
                        revision.value(),
                        null,
                        Instant.EPOCH,
                        FoundBy.WEBHOOK,
                        null,
                        null,
                        "{}",
                        "delivery",
                        null));
        verifyNoMoreInteractions(events);
    }
}
