package de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.item;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.connections.contract.Connection;
import de.tum.cit.aet.hephaestus.context.entities.items.contract.ItemOrigins;
import de.tum.cit.aet.hephaestus.context.entities.items.docs.item.DocumentEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.Outline;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.documentation.OutlineReaders;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineActivityRepository;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineActivityRepository.Activity;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineDocumentRepository;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class OutlineReferencesTest {
    private final Outline sources = mock();
    private final OutlineReaders viewers = mock();
    private final OutlineDocumentRepository documents = mock();
    private final OutlineActivityRepository activities = mock();
    private final ItemOrigins.References words = mock();
    private final OutlineReferences references = new OutlineReferences(sources, documents, viewers, words, activities);
    private final ItemRef item = new ItemRef(7, 41, DocumentEvents.DOCUMENT, 21L);

    @Test
    void shouldDropTheEntirePathOnDenialMoveOrCycle() {
        var root = mock(OutlineDocumentRepository.Reference.class);
        var parent = mock(OutlineDocumentRepository.Reference.class);
        var leaf = mock(OutlineDocumentRepository.Reference.class);
        when(leaf.getNativeId()).thenReturn("leaf");
        when(leaf.getParent()).thenReturn("parent");
        when(parent.getParent()).thenReturn("root");
        when(parent.getTitle()).thenReturn("Guide");
        when(root.getTitle()).thenReturn("Handbook");
        var admitted = Map.of("root", root, "parent", parent, "leaf", leaf);
        assertThat(OutlineReferences.breadcrumb(leaf, admitted)).isEqualTo("Handbook / Guide");
        assertThat(OutlineReferences.breadcrumb(leaf, Map.of("parent", parent))).isNull();
        when(root.getParent()).thenReturn("leaf");
        assertThat(OutlineReferences.breadcrumb(leaf, admitted)).isNull();
        when(root.getParent()).thenReturn(null);
        when(root.getRegistration()).thenReturn(3L);
        assertThat(OutlineReferences.breadcrumb(leaf, admitted)).isNull();
    }

    @Test
    void shouldKeepOnlyTheSectionsThatContainTheCitedLine() {
        var body = "# Top\n## Earlier\n## Current\n```\n# Code\n```\npassage\n# Later";
        assertThat(OutlineReferences.headings(body, 7)).containsExactly("Top", "Current");
        assertThat(OutlineReferences.headings(body, 8)).containsExactly("Later");
    }

    @Test
    void shouldDoNoReadsForAnotherWorkspace() {
        assertThat(references.preview(8, 5, List.of(item))).isEmpty();
        verifyNoInteractions(sources, viewers, documents, activities, words);
    }

    @Test
    void shouldShowNoDocumentThroughAConnectionThatDoesNotImportItOrDoesNotAdmitTheReader() {
        var url = "https://wiki.example.com";
        var importing = new Outline.Server(new Connection(7, 21, "outline", "team"), true, url, url, null, 31L);
        var other = new Outline.Server(new Connection(7, 22, "outline", "other"), true, url, url, null, 31L);
        var now = Instant.parse("2026-12-29T05:00:00Z");
        var admitted =
                new OutlineReaders.Reader(List.of("reader"), List.of(1L), now.minus(OutlineReaders.MAX_AGE), now, 3, 4);
        when(documents.bindings(7, new Long[] {41L}))
                .thenReturn(List.of(new OutlineDocumentRepository.Binding(19L, 41L, 21L)));
        when(sources.active(7)).thenReturn(List.of(other, importing));
        when(viewers.viewer(7, 5, other)).thenReturn(Optional.of(admitted));
        when(viewers.viewer(7, 5, importing)).thenReturn(Optional.empty());

        assertThat(references.preview(7, 5, List.of(item))).isEmpty();
        verify(viewers).viewer(7, 5, importing);
        verifyNoInteractions(activities);
    }

    @Test
    void shouldExcludeStaleForeignAndWithheldEventsAndBatchThePeople() {
        var url = "https://wiki.example.com";
        var source = new Outline.Server(new Connection(7, 21, "outline", "team"), true, url, url, null, 31L);
        var now = Instant.parse("2026-12-29T05:00:00Z");
        var viewer =
                new OutlineReaders.Reader(List.of("reader"), List.of(1L), now.minus(OutlineReaders.MAX_AGE), now, 3, 4);
        var row = mock(OutlineDocumentRepository.Reference.class);
        when(row.getId()).thenReturn(19L);
        when(row.getNativeId()).thenReturn("doc");
        when(row.getPublished()).thenReturn(now.minusSeconds(9));
        when(row.getRegistration()).thenReturn(10L);
        when(row.getGeneration()).thenReturn(11L);
        when(row.getRevision()).thenReturn(12L);
        when(row.getTitle()).thenReturn("Guide");
        when(row.getVisibleCollection()).thenReturn(10L);
        when(row.getCollection()).thenReturn("Docs");
        when(documents.bindings(7, new Long[] {41L}))
                .thenReturn(List.of(new OutlineDocumentRepository.Binding(19L, 41L, 21L)));
        when(sources.active(7)).thenReturn(List.of(source));
        when(viewers.viewer(7, 5, source)).thenReturn(Optional.of(viewer));
        when(words.name("OUTLINE", DocumentEvents.DOCUMENT.value()))
                .thenReturn(new ItemOrigins.Name("document", "documents"));
        when(documents.references(7, source, viewer, Set.of(19L))).thenReturn(List.of(row));
        when(viewers.permitted(source, List.of(19L))).thenReturn(Set.of(19L));
        when(activities.activity(7, 21, Set.of(19L)))
                .thenReturn(List.of(
                        new Activity(19, 12, "REVISED", now.minusSeconds(5), "writer", null, null, 10, 11),
                        new Activity(19, 12, "COMMENTED", now, "writer", "hidden", null, 10, 11),
                        new Activity(19, 12, "COMMENTED", now, "writer", null, "hidden", 10, 11),
                        new Activity(19, 12, "COMMENTED", now, "writer", null, null, 10, 10),
                        new Activity(19, 12, "COMMENTED", now, "writer", null, null, 9, 11),
                        new Activity(19, 11, "COMMENTED", now, "writer", null, null, 10, 11),
                        new Activity(19, 12, "COMMENTED", now.plusSeconds(5), "writer", null, null, 10, 11)));
        when(viewers.permittedSubjects(source, List.of("writer", "hidden"))).thenReturn(Set.of("writer"));
        var result =
                Objects.requireNonNull(references.preview(7, 5, List.of(item)).get(41L));
        assertThat(result.lastActivityKind()).isEqualTo("REVISED");
        assertThat(result.lastActivityAt()).isEqualTo(now.minusSeconds(5));
        assertThat(result.revision()).isEqualTo("12");
        verify(viewers).permittedSubjects(source, List.of("writer", "hidden"));
    }
}
