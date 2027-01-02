package de.tum.cit.aet.hephaestus.context.evidence;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.context.connections.integrations.notebook.NotebookProvider;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import tools.jackson.databind.json.JsonMapper;

@Tag("unit")
class WorkflowVocabularyTest {
    @Test
    void shouldOfferOnlyThePartsAndRelationsOfSelectedKinds() {
        var json = JsonMapper.builder().build();
        var provider = new NotebookProvider(Map.of());
        var work = Mockito.mock(WorkDeclarations.class);
        var declaration = new WorkDeclarations.Declaration(
                "notebook",
                new ItemKind("notebook.note"),
                Objects.requireNonNull(
                        provider.integration().read().parts().kinds().get("notebook.note")),
                Set.of(),
                Set.of(),
                Set.of());
        Mockito.when(work.connected(5)).thenReturn(List.of(declaration));
        var vocabulary = new WorkflowVocabulary(work, json);
        var document = vocabulary.declarations(5L, Set.of("note"), List.of("reader", "judge"));
        assertThat(document).isEqualTo(json.readTree("""
                {"inputs":["links","mentions","note","notebook.book","required sources","targets","text","work"],
                 "roles":["judge","reader"],"kinds":["notebook.note"],"partTypes":["notebook.book","text"],"relations":["links","mentions"]}
                """));
        var other = vocabulary.declarations(5L, Set.of("issue"), List.of("judge"));
        assertThat(other.required("partTypes").isEmpty()).isTrue();
        assertThat(other.required("relations").isEmpty()).isTrue();
        assertThat(other.required("kinds").isEmpty()).isTrue();
    }
}
