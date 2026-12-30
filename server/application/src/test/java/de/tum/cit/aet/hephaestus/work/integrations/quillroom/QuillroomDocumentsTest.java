package de.tum.cit.aet.hephaestus.work.integrations.quillroom;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.connections.connection.ErasureProgress;
import de.tum.cit.aet.hephaestus.connections.contract.Event;
import de.tum.cit.aet.hephaestus.connections.contract.EventHandler.Answer;
import de.tum.cit.aet.hephaestus.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.docs.item.DocumentContentSource;
import de.tum.cit.aet.hephaestus.work.docs.item.DocumentEvents;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineDocumentRepository;
import de.tum.cit.aet.hephaestus.work.integrations.outline.item.DocumentItemSource;
import de.tum.cit.aet.hephaestus.work.registry.ItemSourceRegistry;
import de.tum.cit.aet.hephaestus.work.registry.RegisteredItemLabels;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemSource;
import de.tum.cit.aet.hephaestus.work.spi.ItemSourceAccess;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import org.junit.jupiter.api.Test;

class QuillroomDocumentsTest extends BaseUnitTest {
    private static final PersonIdentity AUTHOR = new PersonIdentity(9L, "ari", null);
    private static final PersonIdentity OTHER = new PersonIdentity(9L, "rowan", null);
    private static final ItemRef WIKI = new ItemRef(7L, 41L, DocumentEvents.DOCUMENT, 19L, null, null, 21L, "OUTLINE");
    private static final ItemRef DRAFT =
            new ItemRef(7L, 42L, DocumentEvents.DOCUMENT, 19L, null, null, 22L, "QUILLROOM");
    private static final ItemRef PEER =
            new ItemRef(7L, 43L, DocumentEvents.DOCUMENT, 19L, null, null, 23L, "QUILLROOM");
    private final QuillroomStore store = new QuillroomStore();
    private final QuillroomDocuments source = new QuillroomDocuments(store);

    @Test
    void shouldRouteCollidingDocumentNumbersByToolAndRefuseUnboundHistory() {
        var documents = mock(OutlineDocumentRepository.class);
        var outline = new DocumentItemSource(documents, mock(), mock(), mock(), mock(), mock());
        var unbound = new ItemRef(7L, 44L, DocumentEvents.DOCUMENT, 19L, null, null);
        deliver(DRAFT, "Plan");
        for (var order : List.of(List.<ItemSource>of(outline, source), List.<ItemSource>of(source, outline))) {
            var registry = new ItemSourceRegistry(order);
            assertThat(registry.sourceFor(WIKI)).isSameAs(outline);
            assertThat(registry.sourceFor(DRAFT)).isSameAs(source);
            assertThat(registry.findSource(unbound)).isEmpty();
            var labels = new RegisteredItemLabels(registry).modelLabels(7L, List.of(DRAFT, PEER, unbound));
            assertThat(labels).containsOnlyKeys(DRAFT.itemId());
            assertThat(Objects.requireNonNull(labels.get(DRAFT.itemId())).title())
                    .isEqualTo("Plan");
        }
        var readers = List.<ItemSourceAccess>of(outline, source);
        assertThat(ItemSourceAccess.owner(readers, WIKI)).contains(outline);
        assertThat(ItemSourceAccess.owner(readers, DRAFT)).contains(source);
        assertThat(ItemSourceAccess.owner(readers, unbound)).isEmpty();
        assertThat(ItemSourceAccess.owner(List.of(outline), DRAFT)).isEmpty();
        assertThat(ItemSourceAccess.owner(List.of(source, source), DRAFT)).isEmpty();
        verifyNoInteractions(documents);

        var withdrawn = new ItemSourceRegistry(List.of(outline));
        assertThat(withdrawn.findSource(DRAFT)).isEmpty();
        assertThat(withdrawn.sourceFor(WIKI)).isSameAs(outline);
    }

    @Test
    void shouldReadOnlySelectedDocumentsAndRecheckAccessAndVersionAtCapture() {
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
        var request = ItemSource.recordRequest(DocumentContentSource.SOURCE, null);
        assertThatThrownBy(() -> source.capture(first, request)).isInstanceOf(ItemCaptureException.class);
        var pinned = source.pin(DRAFT, null);
        var files = source.capture(pinned, request).files();
        assertThat(source.record(pinned, files).path("title").asString()).isEqualTo("Revision");
        assertThat(new String(
                        Objects.requireNonNull(files.get(DocumentContentSource.BODY_KEY)), StandardCharsets.UTF_8))
                .isEqualTo("Text");
        assertThat(source.permits(DRAFT, SourceUsePurpose.AUTOMATED_PRACTICE_REVIEW))
                .isTrue();
        assertThat(source.permits(DRAFT, SourceUsePurpose.CONVERSATIONAL_MENTORING))
                .isTrue();
        assertThat(source.permits(PEER, SourceUsePurpose.CONVERSATIONAL_MENTORING))
                .isFalse();

        store.attest(DRAFT, Set.of(OTHER));
        assertThatThrownBy(() -> source.capture(pinned, request)).isInstanceOf(ItemCaptureException.class);
        store.deselect(DRAFT);
        assertThat(source.permits(DRAFT, SourceUsePurpose.CONVERSATIONAL_MENTORING))
                .isFalse();
        assertThatThrownBy(() -> source.capture(pinned, request)).isInstanceOf(ItemCaptureException.class);
        assertThat(source.labels(7L, List.of(DRAFT))).isEmpty();
    }

    @Test
    void shouldEraseAfterUninstallWithoutTouchingThePeerOrRestoringOldDataOnReselection() {
        deliver(DRAFT, "First");
        deliver(PEER, "Other server");
        store.deselect(DRAFT);
        var withoutReader = new ItemSourceRegistry(List.of());
        assertThat(withoutReader.findSource(DRAFT)).isEmpty();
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
