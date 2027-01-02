package de.tum.cit.aet.hephaestus.context.queries;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderVersion;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemEventService;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemIndexService;
import de.tum.cit.aet.hephaestus.context.entities.items.docs.item.DocumentEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.docs.item.DocumentItemDescriptor;
import de.tum.cit.aet.hephaestus.context.entities.items.item.Item;
import de.tum.cit.aet.hephaestus.context.entities.items.item.ItemRepository;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.StoredWorkReads;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.PullRequestItemDescriptor;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmVersion;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.FoundBy;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemDescriptor;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemEventChange;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemEventInput;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemEventName;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ProviderOccasion;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RetainedOccasions;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.GitLabMergeRequestDescriptor;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

@Tag("unit")
class ObservedChangeTest {
    private final ItemRepository items = mock(ItemRepository.class);
    private final ItemEventService events = mock(ItemEventService.class);
    private final RetainedOccasions reader = mock(RetainedOccasions.class);
    private final StoredWorkReads stored = mock();
    private final ItemIndexService index = new ItemIndexService(items, events, new ObjectProvider<StoredWorkReads>() {
        @Override
        public StoredWorkReads getObject() {
            return stored;
        }
    });

    private ItemRef selected(ItemKind kind) {
        var item = mock(Item.class);
        when(item.getId()).thenReturn(3L);
        when(item.getWorkspaceId()).thenReturn(1L);
        when(item.getActingConnectionId()).thenReturn(2L);
        when(item.getKind()).thenReturn(kind);
        when(items.lockByIdAndWorkspaceId(3L, 1L)).thenReturn(Optional.of(item));
        var ref = new ItemRef(1, 3, kind, 2L);
        when(stored.require(ref)).thenReturn(reader);
        return ref;
    }

    @Test
    void pinsOnlyTheDocumentRevisionThatWasObserved() {
        var ref = selected(DocumentEvents.DOCUMENT);
        var version = DocumentEvents.atRevision(new ItemVersion("a".repeat(64), null), 2L);
        when(reader.currentVersion(ref)).thenReturn(Optional.of(version));
        for (String seen : List.of("1", "2"))
            index.recordObservation(
                    new DocumentItemDescriptor(),
                    new ProviderOccasion(
                            ref,
                            DocumentEvents.PUBLISHED,
                            new ProviderVersion(seen),
                            Instant.EPOCH,
                            FoundBy.WEBHOOK,
                            null,
                            null,
                            null));
        verify(events)
                .record(new ItemEventInput(
                        1,
                        3,
                        DocumentEvents.PUBLISHED,
                        version.value(),
                        null,
                        Instant.EPOCH,
                        FoundBy.WEBHOOK,
                        null,
                        null));
        verifyNoMoreInteractions(events);
    }

    @Test
    void keepsTheOriginalEvidenceOnlyWithARecoverableFence() {
        var ref = selected(new ItemKind(ItemKind.GITHUB_PULL_REQUEST));
        var name = new ItemEventName("github.pull_request.opened");
        when(reader.currentVersion(ref))
                .thenThrow(new ItemCaptureException(ItemCaptureCode.VERSION_UNAVAILABLE, "No base"));
        when(reader.pendingFence(ref)).thenReturn(Optional.of("fence")).thenReturn(Optional.empty());
        when(reader.retain(ref, null, FoundBy.SYNC)).thenReturn("{}");
        var changes = List.of(ItemEventChange.value("head", ItemEventChange.Side.NEW, "b"));
        for (String key : List.of("first", "second"))
            index.recordObservation(
                    new PullRequestItemDescriptor(),
                    new ProviderOccasion(ref, name, null, Instant.EPOCH, FoundBy.SYNC, 4L, key, null, changes));
        verify(events)
                .record(new ItemEventInput(
                                1, 3, name, null, "fence", Instant.EPOCH, FoundBy.SYNC, 4L, null, "{}", "first", null)
                        .changing(null, changes));
        verify(events, times(2)).opening(ref, name);
        verify(events).unavailable(ItemCaptureCode.VERSION_UNAVAILABLE);
        verify(events).recordWithheld(ref, name, Instant.EPOCH, FoundBy.SYNC, 4L, "second", changes);
        verifyNoMoreInteractions(events);
    }

    @Test
    void aLateOpeningCannotPinTheHeadOfALaterPush() {
        for (var descriptor :
                List.<ItemDescriptor>of(new PullRequestItemDescriptor(), new GitLabMergeRequestDescriptor())) {
            var ref = selected(descriptor.kind());
            var name = new ItemEventName(ref.kind().value() + ".opened");
            when(events.opening(ref, name)).thenReturn(Optional.of(true));
            index.recordObservation(
                    descriptor, new ProviderOccasion(ref, name, null, Instant.EPOCH, FoundBy.SYNC, null, null, null));
            verify(events).opening(ref, name);
        }
        verifyNoMoreInteractions(events);
        verifyNoInteractions(reader);
    }

    @Test
    void usesTheSameRevisionAsSyncAndRejectsAnOlderHead() {
        var ref = selected(new ItemKind(ItemKind.GITHUB_PULL_REQUEST));
        var head = "a".repeat(40);
        var revision = ScmVersion.pullRequest("b".repeat(40), head, "Title", "Body");
        var name = new ItemEventName("github.pull_request.opened");
        when(reader.currentVersion(ref)).thenReturn(Optional.of(revision));
        when(reader.retain(ref, revision, FoundBy.WEBHOOK)).thenReturn("{}");
        for (String seen : List.of("c".repeat(40), head))
            index.recordObservation(
                    new PullRequestItemDescriptor(),
                    new ProviderOccasion(
                            ref, name, new ProviderVersion(seen), Instant.EPOCH, FoundBy.WEBHOOK, null, null, null));
        verify(events, times(2)).opening(ref, name);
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
                        null,
                        null));
        verifyNoMoreInteractions(events);
    }
}
