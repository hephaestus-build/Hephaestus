package de.tum.cit.aet.hephaestus.work.evidence;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.connections.integrations.notebook.NotebookProvider;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

@Tag("unit")
class WorkflowVocabularyTest {
    @Test
    void shouldOfferOnlyThePartsAndRelationsOfSelectedKinds() {
        var json = JsonMapper.builder().build();
        var provider = new NotebookProvider(Map.of());
        var vocabulary = new WorkflowVocabulary(List.of(provider.integration()), json);
        var document = vocabulary.declarations(Set.of("document"), List.of("reader", "judge"));
        assertThat(document).isEqualTo(json.readTree("""
                {"inputs":["body","book","document","links","mentions","required sources","targets","work"],
                 "roles":["judge","reader"],"kinds":["note"],"parts":["body","book"],"relations":["links","mentions"]}
                """));
        var other = vocabulary.declarations(Set.of("issue"), List.of("judge"));
        assertThat(other.required("parts").isEmpty()).isTrue();
        assertThat(other.required("relations").isEmpty()).isTrue();
        assertThat(other.required("kinds").isEmpty()).isTrue();
    }
}
