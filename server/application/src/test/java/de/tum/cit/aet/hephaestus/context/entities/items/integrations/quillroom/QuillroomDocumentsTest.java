package de.tum.cit.aet.hephaestus.context.entities.items.integrations.quillroom;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.connections.connection.ErasureProgress;
import de.tum.cit.aet.hephaestus.context.connections.connection.ItemReaders;
import de.tum.cit.aet.hephaestus.context.connections.contract.Event;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventHandler.Answer;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.context.entities.items.docs.item.DocumentEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.RegisteredItemLabels;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.StoredWorkReads;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.WorkRead;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineDocumentRepository;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.item.DocumentItemSource;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.junit.jupiter.api.Test;

class QuillroomDocumentsTest extends BaseUnitTest {
    private static final PersonIdentity AUTHOR = new PersonIdentity(9L, "ari", null);
    private static final PersonIdentity OTHER = new PersonIdentity(9L, "rowan", null);
    private static final ItemRef WIKI = new ItemRef(7L, 41L, DocumentEvents.DOCUMENT, 21L);
    private static final ItemRef DRAFT = new ItemRef(7L, 42L, QuillroomWork.DOCUMENT, 22L);
    private static final ItemRef PEER = new ItemRef(7L, 43L, QuillroomWork.DOCUMENT, 23L);
    private final QuillroomStore store = new QuillroomStore();
    private final QuillroomDocuments source = new QuillroomDocuments(store);

    @Test
    void shouldRouteCollidingDocumentNumbersByToolAndRefuseUnboundHistory() {
        var documents = mock(OutlineDocumentRepository.class);
        var outline = new DocumentItemSource(documents, mock(), mock());
        var unbound = new ItemRef(7L, 44L, DocumentEvents.DOCUMENT, null);
        deliver(DRAFT, "Plan");
        var installed = mock(ItemReaders.class);
        WorkRead<?> wiki = mock();
        WorkRead<?> draft = mock();
        when(wiki.pins()).thenReturn(outline);
        when(wiki.permissions()).thenReturn(outline);
        when(draft.pins()).thenReturn(source);
        when(draft.permissions()).thenReturn(source);
        when(installed.installed()).thenReturn(Map.of("outline", wiki, "quillroom", draft));
        var stored = new StoredWorkReads(installed, mock(), mock());
        assertThat(stored.require(WIKI)).isSameAs(outline);
        assertThat(stored.require(DRAFT)).isSameAs(source);
        // The tool knows its work after the connection is gone, and nobody reads that work.
        assertThat(stored.pins(unbound)).contains(outline);
        var labels = new RegisteredItemLabels(stored).modelLabels(7L, List.of(DRAFT, PEER, unbound));
        assertThat(labels).containsOnlyKeys(DRAFT.itemId());
        assertThat(Objects.requireNonNull(labels.get(DRAFT.itemId())).title()).isEqualTo("Plan");
        assertThat(stored.permissions(WIKI)).contains(outline);
        assertThat(stored.permissions(DRAFT)).contains(source);
        assertThat(stored.permissions(unbound)).isEmpty();
        verifyNoInteractions(documents);

        when(installed.installed()).thenReturn(Map.of("outline", wiki));
        assertThat(stored.pins(DRAFT)).isEmpty();
        assertThat(stored.permissions(DRAFT)).isEmpty();
        assertThat(stored.require(WIKI)).isSameAs(outline);
    }

    @Test
    void shouldReadOnlySelectedDocumentsAndRecheckAccessAndVersionAtPin() {
        var original = event(DRAFT, "First proposal");
        var steps = mock(EventSteps.class);
        assertThat(source.handle(original, steps)).isInstanceOf(Answer.Skipped.class);
        store.select(DRAFT);
        assertThat(source.handle(
                        new Event(
                                "quillroom",
                                "document",
                                8L,
                                Instant.EPOCH,
                                original.content(),
                                original.connection(),
                                null),
                        steps))
                .isInstanceOf(Answer.Skipped.class);
        assertThat(source.handle(
                        new Event("quillroom", "document", 7L, Instant.EPOCH, "{}", original.connection(), null),
                        steps))
                .isInstanceOf(Answer.Unreadable.class);
        verifyNoInteractions(steps);
        when(steps.claimEvent()).thenReturn(true, false);
        assertThat(source.handle(original, steps)).isInstanceOf(Answer.Done.class);
        assertThat(source.permits(DRAFT, SourceUsePurpose.AUTOMATED_PRACTICE_REVIEW))
                .isFalse();
        store.attest(DRAFT, Set.of(AUTHOR, OTHER));
        assertThatThrownBy(() -> source.pin(DRAFT, null)).isInstanceOf(ItemCaptureException.class);
        store.attest(DRAFT, Set.of(AUTHOR));
        var first = source.pin(DRAFT, null);
        assertThat(first.roles().getFirst().identity()).isEqualTo(AUTHOR);
        deliver(DRAFT, "Revision");
        assertThat(source.handle(original, steps)).isInstanceOf(Answer.Done.class);
        assertThatThrownBy(() -> source.pin(DRAFT, first.version())).isInstanceOf(ItemCaptureException.class);
        var pinned = source.pin(DRAFT, null);
        assertThat(source.permits(DRAFT, SourceUsePurpose.AUTOMATED_PRACTICE_REVIEW))
                .isTrue();
        assertThat(source.permits(DRAFT, SourceUsePurpose.CONVERSATIONAL_MENTORING))
                .isTrue();
        assertThat(source.permits(PEER, SourceUsePurpose.CONVERSATIONAL_MENTORING))
                .isFalse();

        store.attest(DRAFT, Set.of(OTHER));
        assertThat(source.pin(DRAFT, pinned.version()).roles().getFirst().identity())
                .isEqualTo(OTHER);
        assertThat(pinned.roles().getFirst().identity()).isEqualTo(AUTHOR);
        store.deselect(DRAFT);
        assertThat(source.permits(DRAFT, SourceUsePurpose.CONVERSATIONAL_MENTORING))
                .isFalse();
        assertThatThrownBy(() -> source.pin(DRAFT, pinned.version())).isInstanceOf(ItemCaptureException.class);
        assertThat(source.labels(7L, List.of(DRAFT))).isEmpty();
    }

    @Test
    void shouldEraseAfterUninstallWithoutTouchingThePeerOrRestoringOldDataOnReselection() {
        deliver(DRAFT, "First");
        deliver(PEER, "Other server");
        store.deselect(DRAFT);
        var withoutReader = new StoredWorkReads(mock(), mock(), mock());
        assertThat(withoutReader.pins(DRAFT)).isEmpty();
        var ended = new WorkspaceConnectionRef(QuillroomWork.KIND, 7L, null, 22L);
        assertThat(store.erase(ended)).isEqualTo(ErasureProgress.DONE);
        assertThat(store.erase(ended)).isEqualTo(ErasureProgress.DONE);
        store.select(DRAFT);
        store.attest(DRAFT, Set.of(AUTHOR));
        assertThat(store.read(DRAFT)).isEmpty();
        assertThat(store.read(PEER).orElseThrow().title()).isEqualTo("Other server");
    }

    private void deliver(ItemRef item, String title) {
        store.select(item);
        var steps = mock(EventSteps.class);
        when(steps.claimEvent()).thenReturn(true);
        assertThat(source.handle(event(item, title), steps)).isInstanceOf(Answer.Done.class);
        assertThat(store.read(item)).isEmpty();
        store.attest(item, Set.of(AUTHOR));
    }

    private static Event event(ItemRef item, String title) {
        return new Event(
                "quillroom",
                "document",
                item.workspaceId(),
                Instant.EPOCH,
                """
                {"title":"%s","body":"Text"}
                """.formatted(title),
                new QuillroomDocuments.Delivery(item),
                null);
    }
}
