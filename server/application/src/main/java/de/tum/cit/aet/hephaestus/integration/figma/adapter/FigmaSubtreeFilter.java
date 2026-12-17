package de.tum.cit.aet.hephaestus.integration.figma.adapter;

import de.tum.cit.aet.hephaestus.integration.figma.client.FigmaClient;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/** The scope boundary for a linked read (ADR 0185, rule 4). Only a kept result can supply a snapshot. */
public final class FigmaSubtreeFilter {
    private static final Set<String> ROOT_TYPES = Set.of("CANVAS", "SECTION", "FRAME");

    private FigmaSubtreeFilter() {}

    public sealed interface Result permits Kept, Refused {}

    public enum Reason {
        MISSING,
        DUPLICATE,
        AMBIGUOUS_ROOT,
        UNSUPPORTED_ROOT,
        HIDDEN_ROOT,
        HIDDEN_ANCESTOR
    }

    public record Refused(Reason reason) implements Result {}

    public enum Limitation {
        HIDDEN,
        EXTERNAL_COMPONENT,
        EXTERNAL_COMPONENT_SET,
        EXTERNAL_STYLE
    }

    public record Kept(JsonNode document, List<Limitation> limitations) implements Result {
        @Override
        public String toString() {
            return "Kept[limitations=" + limitations.size() + "]";
        }
    }

    private record Visit(JsonNode node, boolean hiddenAncestor, boolean insideLink) {}

    /** Search every document, including hidden branches. Taking the first match cannot prove uniqueness. */
    public static Result filter(FigmaClient.Nodes reply, String linkedId) {
        var pending = new ArrayDeque<Visit>();
        var omissions = new Omissions();
        for (var entry : reply.nodes().entrySet()) {
            var node = entry.getValue();
            if (!validNode(node.document())
                    || !entry.getKey().equals(node.document().path("id").stringValue())) {
                return new Refused(Reason.AMBIGUOUS_ROOT);
            }
            omissions.add(node);
            pending.add(new Visit(node.document(), false, false));
        }

        var ids = new HashSet<String>();
        Visit root = null;
        while (!pending.isEmpty()) {
            var visit = pending.remove();
            var node = visit.node();
            String id = node.path("id").stringValue();
            if (!ids.add(id)) return new Refused(linkedId.equals(id) ? Reason.DUPLICATE : Reason.AMBIGUOUS_ROOT);
            if (linkedId.equals(id)) root = visit;
            boolean inside = visit.insideLink() || linkedId.equals(id);
            if (visit.insideLink() && hidden(node)) omissions.hiddenNodes++;
            omissions.definition(node, inside);
            boolean hiddenForChildren = visit.hiddenAncestor() || hidden(node) || contentsHidden(node);
            for (var child : node.path("children")) {
                if (!validNode(child)) return new Refused(Reason.AMBIGUOUS_ROOT);
                String type = child.path("type").stringValue();
                if ("DOCUMENT".equals(type)
                        || ("CANVAS".equals(type)
                                && !"DOCUMENT".equals(node.path("type").stringValue()))) {
                    return new Refused(Reason.AMBIGUOUS_ROOT);
                }
                if (inside && contentsHidden(node) && !hidden(child)) omissions.hiddenNodes++;
                pending.add(new Visit(child, hiddenForChildren, inside));
            }
        }
        if (root == null) return new Refused(Reason.MISSING);
        if (!ROOT_TYPES.contains(root.node().path("type").stringValue())) return new Refused(Reason.UNSUPPORTED_ROOT);
        if (root.hiddenAncestor()) return new Refused(Reason.HIDDEN_ANCESTOR);
        if (hidden(root.node())) return new Refused(Reason.HIDDEN_ROOT);
        return copy(root.node(), omissions);
    }

    private static boolean validNode(JsonNode node) {
        return node.path("id").isString()
                && !node.path("id").stringValue().isBlank()
                && node.path("type").isString()
                && !node.path("type").stringValue().isBlank()
                && (!node.has("children") || node.path("children").isArray())
                && (!node.has("visible") || node.path("visible").isBoolean())
                && (!node.has("sectionContentsHidden")
                        || node.path("sectionContentsHidden").isBoolean());
    }

    private static boolean hidden(JsonNode node) {
        return node.has("visible") && !node.path("visible").booleanValue();
    }

    private static boolean contentsHidden(JsonNode node) {
        return node.has("sectionContentsHidden")
                && node.path("sectionContentsHidden").booleanValue();
    }

    /** A main component can appear both in the tree and in the metadata. Count each omitted definition once. */
    private static final class Omissions {
        private int hiddenNodes;
        private final Set<String> components = new HashSet<>();
        private final Set<String> sets = new HashSet<>();
        private final Set<String> styles = new HashSet<>();
        private final Map<String, String> setByComponent = new HashMap<>();
        private final Set<String> usedComponents = new HashSet<>();
        private final Set<String> usedStyles = new HashSet<>();

        void add(FigmaClient.Node node) {
            for (var entry : node.components().properties()) {
                components.add(entry.getKey());
                var set = entry.getValue().path("componentSetId");
                if (set.isString()) setByComponent.put(entry.getKey(), set.stringValue());
            }
            sets.addAll(node.componentSetIds());
            styles.addAll(node.styles().propertyNames());
        }

        void definition(JsonNode node, boolean inside) {
            String id = node.path("id").stringValue();
            Set<String> bodies;
            switch (node.path("type").stringValue()) {
                case "COMPONENT" -> bodies = components;
                case "COMPONENT_SET" -> {
                    bodies = sets;
                    for (var variant : node.path("children")) {
                        if ("COMPONENT".equals(variant.path("type").asString(""))
                                && variant.path("id").isString())
                            setByComponent.put(variant.path("id").stringValue(), id);
                    }
                }
                default -> {
                    return;
                }
            }
            if (inside) bodies.remove(id);
            else bodies.add(id);
        }

        /** Only references in the visible copy count. A shared page can contain unrelated teams' libraries. */
        void references(JsonNode node) {
            var component = node.path("componentId");
            if ("INSTANCE".equals(node.path("type").stringValue()) && component.isString())
                usedComponents.add(component.stringValue());
            for (var style : node.path("styles")) {
                if (style.isString()) usedStyles.add(style.stringValue());
            }
        }

        List<Limitation> list() {
            components.retainAll(usedComponents);
            setByComponent.keySet().retainAll(usedComponents);
            sets.retainAll(new HashSet<>(setByComponent.values()));
            styles.retainAll(usedStyles);
            var limitations = new ArrayList<Limitation>();
            limitations.addAll(Collections.nCopies(hiddenNodes, Limitation.HIDDEN));
            limitations.addAll(Collections.nCopies(components.size(), Limitation.EXTERNAL_COMPONENT));
            limitations.addAll(Collections.nCopies(sets.size(), Limitation.EXTERNAL_COMPONENT_SET));
            limitations.addAll(Collections.nCopies(styles.size(), Limitation.EXTERNAL_STYLE));
            return List.copyOf(limitations);
        }
    }

    private record Copy(JsonNode source, ObjectNode target) {}

    private static Kept copy(JsonNode root, Omissions omissions) {
        var document = JsonNodeFactory.instance.objectNode();
        var pending = new ArrayDeque<Copy>();
        pending.add(new Copy(root, document));
        while (!pending.isEmpty()) {
            var next = pending.remove();
            var source = next.source();
            copyFields(source, next.target());
            omissions.references(next.target());
            if (!source.has("children")) continue;
            var children = next.target().putArray("children");
            if (contentsHidden(source)) continue;
            for (var child : source.path("children")) {
                if (!hidden(child)) pending.add(new Copy(child, children.addObject()));
            }
        }
        return new Kept(document, omissions.list());
    }

    /** Project local fields into a new tree. Never follow a reference or copy an arbitrary nested object. */
    private static void copyFields(JsonNode source, ObjectNode target) {
        scalars(
                source,
                target,
                "id",
                "type",
                "name",
                "characters",
                "text",
                "componentId",
                "layoutMode",
                "numRows",
                "numColumns",
                "sectionContentsHidden");
        if (source.path("text").isObject()) scalars(source.path("text"), target.putObject("text"), "characters");
        if (source.path("absoluteBoundingBox").isObject()) {
            scalars(
                    source.path("absoluteBoundingBox"),
                    target.putObject("absoluteBoundingBox"),
                    "x",
                    "y",
                    "width",
                    "height");
        }
        for (var end : List.of("connectorStart", "connectorEnd")) {
            if (source.path(end).isObject()) scalars(source.path(end), target.putObject(end), "endpointNodeId");
        }
        if (source.path("styles").isObject()) {
            var styles = target.putObject("styles");
            source.path("styles").properties().forEach(entry -> {
                if (entry.getValue().isString()) styles.set(entry.getKey(), entry.getValue());
            });
        }
        // componentProperties can repeat hidden text and names from an external set. Visible text is in children.
        if (source.path("overrides").isArray()) {
            var overrides = target.putArray("overrides");
            for (var override : source.path("overrides")) {
                var out = overrides.addObject();
                scalars(override, out, "id");
                var fields = out.putArray("overriddenFields");
                for (var field : override.path("overriddenFields")) {
                    if (field.isString()) fields.add(field);
                }
            }
        }
    }

    private static void scalars(JsonNode source, ObjectNode target, String... names) {
        for (String name : names) {
            var value = source.path(name);
            if (value.isString() || value.isBoolean() || value.isNumber()) target.set(name, value);
        }
    }
}
