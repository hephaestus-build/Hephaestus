package de.tum.cit.aet.hephaestus.work.activity.overview;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.platform.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.registry.IntegrationManifestRegistry;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmManifest;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/** The types of work of all tools: the key that addresses and answers carry, and the stored kind behind it. */
@Component
@ConditionalOnServerRole
class WorkTypes {
    private static final Set<ItemKind> STORED = Set.of(ScmItemEvents.PULL_REQUEST, ScmItemEvents.ISSUE);

    record Type(IntegrationKind tool, ItemKind kind) {
        /** Whether Hephaestus stores the facts of such work, so that a query can count and filter it. */
        boolean stored() {
            return kind.isRepositoryWork();
        }

        /** The tool and the kind as the database has them. */
        String code() {
            return tool.name() + ":" + kind.value();
        }
    }

    private final Map<String, Type> byKey = new HashMap<>();
    private final Map<String, String> keys = new HashMap<>();
    private final Map<String, String> measures = new HashMap<>();
    private final Map<IntegrationKind, List<Counted>> counted = new HashMap<>();

    /** One count of a tool: the items of one type on which the activities of one measure happened. */
    record Counted(String measure, Type type) {}

    /** The word of a tool for its repositories, such as "project", and the tool. */
    private final Map<String, IntegrationKind> places = new HashMap<>();

    /** The word of a tool for its teams, such as "group", and the tool. */
    private final Map<String, IntegrationKind> teams = new HashMap<>();

    WorkTypes(IntegrationManifestRegistry manifests) {
        for (var tool : manifests.registeredKinds()) {
            var manifest = manifests.manifestFor(tool).orElseThrow();
            if (manifest instanceof ScmManifest scm) teams.put(scm.teamName().one(), tool);
            manifest.workTypes().stream()
                    .filter(declared -> declared.kind().isRepository())
                    .forEach(declared -> {
                        if (places.putIfAbsent(declared.code(), tool) != null)
                            throw new IllegalStateException("Two tools have the word " + declared.code());
                    });
            manifest.workTypes().stream()
                    // A repository, a file and a review are parts of work, and no list has them as items.
                    .filter(declared -> !declared.kind().isRepositoryWork() || STORED.contains(declared.kind()))
                    .forEach(declared -> {
                        var type = new Type(tool, declared.kind());
                        var key = declared.key(tool);
                        if (byKey.putIfAbsent(key, type) != null)
                            throw new IllegalStateException("Two kinds of work have the type " + key);
                        keys.put(type.code(), key);
                    });
            var counts = new LinkedHashSet<Counted>();
            for (var word : manifest.activityWords()) {
                measures.put(tool.name() + ":" + word.code(), word.measure());
                word.on().stream()
                        .sorted(Comparator.comparing(ItemKind::value))
                        .map(kind -> new Type(tool, kind))
                        .filter(type -> keys.containsKey(type.code()))
                        .forEach(type -> counts.add(new Counted(word.measure(), type)));
            }
            counted.put(tool, List.copyOf(counts));
        }
    }

    /** The type behind a key of a request. An unknown key is refused: to ignore it would widen the answer. */
    Type require(String key) {
        var type = byKey.get(key);
        if (type == null) throw new InvalidInputException("No tool has this type of work. Check the address.");
        return type;
    }

    /** All types of a tool, whatever number of connections it has. An unknown tool is refused, as an unknown type is. */
    Set<Type> ofTool(String tool) {
        var found = byKey.values().stream()
                .filter(type -> type.tool().name().equalsIgnoreCase(tool))
                .collect(Collectors.toSet());
        if (found.isEmpty()) throw new InvalidInputException("There is no work of this tool. Check the address.");
        return found;
    }

    /** The counts of a tool in the order in which it declares its activities. */
    List<Counted> counted(IntegrationKind tool) {
        return counted.getOrDefault(tool, List.of());
    }

    /** The measure that an activity of a tool counts for. An activity that the tool does not declare counts alone. */
    String measure(String tool, String activity) {
        return measures.getOrDefault(tool + ":" + activity, activity);
    }

    /** A measure of a request. An unknown one is refused: to ignore it would widen the answer. */
    String requireMeasure(String measure) {
        if (!measures.containsValue(measure))
            throw new InvalidInputException("No tool has this activity. Check the address.");
        return measure;
    }

    /** The repositories that a query names, each with its tool as the database has it. */
    String[] places(WorkItemQuery query) {
        return places.entrySet().stream()
                .flatMap(place -> query.all(place.getKey()).stream()
                        .map(id -> place.getValue().name() + ":" + id))
                .toArray(String[]::new);
    }

    /** The connected groups that a query names, each with its tool as the database has it. */
    Set<String> organizations(WorkItemQuery query) {
        var tool = teams.get("group");
        return tool == null
                ? Set.of()
                : query.all("group").stream().map(id -> tool.name() + ":" + id).collect(Collectors.toSet());
    }

    /** The types whose facts Hephaestus stores: the work in a repository or project. */
    Set<Type> stored() {
        return byKey.values().stream().filter(Type::stored).collect(Collectors.toSet());
    }

    String key(String code) {
        var key = keys.get(code);
        if (key == null) throw new IllegalStateException("No tool declares the work " + code);
        return key;
    }

    String key(String tool, String kind) {
        return key(tool + ":" + kind);
    }
}
