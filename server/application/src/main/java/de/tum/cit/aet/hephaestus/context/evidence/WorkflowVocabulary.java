package de.tum.cit.aet.hephaestus.context.evidence;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Names a workflow can use. Reading an item still requires authorization at the time of the read. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class WorkflowVocabulary {
    private final WorkDeclarations work;
    private final JsonMapper json;

    public JsonNode declarations(long workspaceId, Set<String> selected, Collection<String> roles) {
        var kinds = new TreeSet<String>();
        var parts = new TreeSet<String>();
        var relations = new TreeSet<String>();
        for (var declaration : work.connected(workspaceId)) {
            var kind = declaration.read();
            if (!selected.contains(kind.common())) continue;
            kinds.add(declaration.kind().value());
            kind.parts().keySet().forEach(type -> parts.add(type.wire()));
            relations.addAll(kind.relations().keySet());
        }
        // Every reader can follow links that occur in the opened text.
        if (!kinds.isEmpty()) relations.add("links");
        var inputs = new TreeSet<>(List.of("work", "targets", "required sources"));
        inputs.addAll(selected);
        inputs.addAll(parts);
        inputs.addAll(relations);
        var names = json.createObjectNode();
        names.set("inputs", json.valueToTree(inputs));
        names.set("roles", json.valueToTree(new TreeSet<>(roles)));
        names.set("kinds", json.valueToTree(kinds));
        names.set("partTypes", json.valueToTree(parts));
        names.set("relations", json.valueToTree(relations));
        return names;
    }
}
