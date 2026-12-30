package de.tum.cit.aet.hephaestus.work.outline.item;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.connections.provider.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.api.WorkRelationDTO.WorkRelationKind;
import de.tum.cit.aet.hephaestus.work.docs.item.DocumentEvents;
import de.tum.cit.aet.hephaestus.work.outline.domain.OutlineDocumentRepository;
import de.tum.cit.aet.hephaestus.work.outline.domain.OutlineDocumentRepository.Relative;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemReferenceSource.Preview;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageRequest;

@Tag("unit")
class OutlineRelationsTest {
    private final OutlineDocumentRepository documents = mock();
    private final ItemIndexService items = mock();
    private final OutlineReferences references = mock();
    private final OutlineRelations relations = new OutlineRelations(documents, items, references);

    @Test
    void shouldRequireTheSameAdmittedEndpointsAndOccurrenceAfterTheRead() {
        var root = new ItemRef(7, 41, DocumentEvents.DOCUMENT, 19L, null, null, 21L, "OUTLINE");
        var child = new ItemRef(7, 42, DocumentEvents.DOCUMENT, 20L, null, null, 21L, "OUTLINE");
        var origin = ProviderReference.Origin.connection(21, IntegrationKind.OUTLINE, "https://wiki.example.com");
        var parent = mock(ProviderReference.Visible.class);
        var visible = mock(ProviderReference.Visible.class);
        when(parent.origin()).thenReturn(origin);
        when(visible.origin()).thenReturn(origin);
        when(visible.path()).thenReturn("Parent");
        var source = new WorkspaceConnectionRef(IntegrationKind.OUTLINE, 7, null, 21);
        var link = new Relative(20, false, 4, 5);
        var page = PageRequest.of(0, 100);
        when(documents.relatives(7, 21, 19, 3, page)).thenReturn(List.of(link));
        when(items.documentImports(source, List.of(20L))).thenReturn(List.of(42L));
        var index = new ItemIndexService.IndexedItem(child, false, 21L);
        when(items.findAllIndexed(7, List.of(42L))).thenReturn(Map.of(42L, index));
        var rootPreview = new Preview(parent, null, "3");
        var both = Map.of(41L, rootPreview, 42L, new Preview(visible, null, "4"));
        when(references.preview(7, 5, List.of(child, root))).thenReturn(both);
        assertThat(relations.related(root, 5, parent, "3", 5)).singleElement().satisfies(relation -> {
            assertThat(relation.kind()).isEqualTo(WorkRelationKind.CHILD);
            assertThat(relation.item().id()).isEqualTo("42");
        });
        when(references.preview(7, 5, List.of(child, root))).thenReturn(Map.of(41L, rootPreview));
        assertThat(relations.related(root, 5, parent, "3", 5)).isEmpty();
        when(references.preview(7, 5, List.of(child, root))).thenReturn(both);
        when(documents.relatives(7, 21, 19, 3, page))
                .thenReturn(List.of(link))
                .thenReturn(List.of(new Relative(20, false, 4, 6)));
        assertThat(relations.related(root, 5, parent, "3", 5)).isEmpty();
        assertThat(relations.related(root, 5, parent, "not-a-revision", 5)).isEmpty();
        when(items.findAllIndexed(7, List.of(42L)))
                .thenReturn(Map.of(42L, new ItemIndexService.IndexedItem(child, true, 21L)));
        assertThat(relations.related(root, 5, parent, "3", 5)).isEmpty();
    }
}
