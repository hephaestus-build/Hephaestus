package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.version.PracticeDefinition;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.spi.CapturedApplicability;
import de.tum.cit.aet.hephaestus.work.spi.ItemSnapshot;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class ReviewSourceReads {
    private final JsonMapper json;
    private final List<CapturedApplicability> applicability;
    /** The sources that these practice versions read, and those that their applicability conditions read. */
    Set<SourceKind> readKinds(ItemSnapshot item, List<JsonNode> definitions) {
        var kinds = new HashSet<SourceKind>();
        for (var raw : definitions) {
            var definition = json.treeToValue(raw, PracticeDefinition.class);
            definition.reads().sources().forEach(read -> kinds.add(read.source()));
            var conditions = definition.appliesWhen();
            if (conditions == null) continue;
            var clauses = conditions.anyOf().stream()
                    .map(condition -> new CapturedApplicability.Condition(
                            condition.changedPath(),
                            condition.diffContains(),
                            condition.hasItems(),
                            Boolean.TRUE.equals(condition.merged())))
                    .toList();
            for (var adapter : applicability)
                adapter.evaluate(item.item().kind(), clauses, List.of(), Map.of())
                        .forEach(clause -> kinds.add(clause.readFrom()));
        }
        return Set.copyOf(kinds);
    }
}
