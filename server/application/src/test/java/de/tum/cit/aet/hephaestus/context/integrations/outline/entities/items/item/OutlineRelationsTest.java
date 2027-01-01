package de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.item;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.context.entities.items.docs.item.DocumentEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemReferenceSource.Preview;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineWorkRepository;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineWorkRepository.Relative;
import de.tum.cit.aet.hephaestus.context.queries.WorkRelationDTO.WorkRelationKind;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class OutlineRelationsTest {
    private final OutlineWorkRepository documents = mock();
    private final OutlineReferences references = mock();
    private final OutlineRelations relations = new OutlineRelations(documents, references);

    @Test
    void shouldRequireTheSameAdmittedEndpointsAndOccurrenceAfterTheRead() {
        var root = new ItemRef(7, 41, DocumentEvents.DOCUMENT, 21L);
        var child = new ItemRef(7, 42, DocumentEvents.DOCUMENT, 21L);
        var origin = ProviderReference.Origin.connection(21, IntegrationKind.OUTLINE, "https://wiki.example.com");
        var parent = mock(ProviderReference.Visible.class);
        var visible = mock(ProviderReference.Visible.class);
        when(parent.origin()).thenReturn(origin);
        when(visible.origin()).thenReturn(origin);
        when(visible.path()).thenReturn("Parent");
        var link = new Relative(41, 19, 21, 4, 3, 42, 20, 5, false);
        when(documents.relatives(7, List.of(41L))).thenReturn(List.of(link));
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
        when(documents.relatives(7, List.of(41L)))
                .thenReturn(List.of(link))
                .thenReturn(List.of(new Relative(41, 19, 21, 4, 3, 42, 20, 6, false)));
        assertThat(relations.related(root, 5, parent, "3", 5)).isEmpty();
        assertThat(relations.related(root, 5, parent, "not-a-revision", 5)).isEmpty();
        when(documents.relatives(7, List.of(41L))).thenReturn(List.of());
        assertThat(relations.related(root, 5, parent, "3", 5)).isEmpty();
    }
}
