package de.tum.cit.aet.hephaestus.integration.apollon.adapter;

import static de.tum.cit.aet.hephaestus.integration.core.spi.SnapshotRefusal.CONTAINS_ASSESSMENTS;
import static de.tum.cit.aet.hephaestus.integration.core.spi.SnapshotRefusal.CONTAINS_CREDENTIAL;
import static de.tum.cit.aet.hephaestus.integration.core.spi.SnapshotRefusal.MALFORMED;
import static de.tum.cit.aet.hephaestus.integration.core.spi.SnapshotRefusal.TOO_LARGE;
import static de.tum.cit.aet.hephaestus.integration.core.spi.SnapshotRefusal.UNKNOWN_FIELD;
import static de.tum.cit.aet.hephaestus.integration.core.spi.SnapshotRefusal.UNSUPPORTED_CONTENT;
import static de.tum.cit.aet.hephaestus.integration.core.spi.SnapshotRefusal.UNSUPPORTED_VERSION;

import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.integration.core.spi.ItemKind;
import de.tum.cit.aet.hephaestus.integration.core.spi.SnapshotIndex;
import de.tum.cit.aet.hephaestus.integration.core.spi.SnapshotIndexer;
import de.tum.cit.aet.hephaestus.integration.core.spi.SnapshotRefusedException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Reads the class-diagram subset of the Apollon 4.0–4.2 model format, as published in Apollon 5.5.1. */
@Component
@ConditionalOnServerRole
public class ApollonModelIndexer implements SnapshotIndexer {
    private static final ItemKind MODEL = new ItemKind("team.model");
    private static final String NORMALIZER = "apollon-model/1";
    private static final Pattern VERSION = Pattern.compile("4\\.[0-2]\\.\\d+");

    private static final int MAX_BYTES = 2 * 1024 * 1024;
    private static final int MAX_ELEMENTS = 5_000;

    /** A class name can appear in many member and relationship lines. Bound the text while building it. */
    private static final int MAX_TEXT_BYTES = 8 * 1024 * 1024;

    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .build();

    private static final Set<String> DIAGRAM_TYPES = Set.of(
            "ClassDiagram",
            "ObjectDiagram",
            "ActivityDiagram",
            "UseCaseDiagram",
            "CommunicationDiagram",
            "ComponentDiagram",
            "DeploymentDiagram",
            "PetriNet",
            "ReachabilityGraph",
            "SyntaxTree",
            "Flowchart",
            "BPMN",
            "Sfc");
    private static final Set<String> ROOT_KEYS =
            Set.of("version", "type", "title", "nodes", "edges", "assessments", "interactive");
    private static final Set<String> NODE_KEYS =
            Set.of("id", "type", "position", "width", "height", "parentId", "data", "measured");
    private static final Set<String> EDGE_KEYS =
            Set.of("id", "type", "source", "target", "sourceHandle", "targetHandle", "data");
    private static final Set<String> NODE_DATA_KEYS = Set.of(
            "name",
            "stereotype",
            "isAbstract",
            "attributes",
            "methods",
            "fillColor",
            "strokeColor",
            "textColor",
            "tags");
    private static final Set<String> MEMBER_KEYS =
            Set.of("id", "name", "isAbstract", "fillColor", "strokeColor", "textColor", "tags");
    private static final Set<String> EDGE_DATA_KEYS = Set.of(
            "sourceMultiplicity",
            "targetMultiplicity",
            "sourceRole",
            "targetRole",
            "label",
            "points",
            "sourceAnchor",
            "targetAnchor",
            "isManuallyLayouted",
            "messages",
            "fillColor",
            "strokeColor",
            "textColor",
            "tags");
    private static final Set<String> ASSESSMENT_KEYS = Set.of("highlight", "assessmentNote", "score", "feedback");
    private static final Set<String> POINT_KEYS = Set.of("x", "y");
    private static final Set<String> SIZE_KEYS = Set.of("width", "height");
    private static final Set<String> ANCHOR_KEYS = Set.of("side", "ratio");
    private static final Set<String> INTERACTIVE_KEYS = Set.of("elements", "relationships");

    /** The marks Apollon draws at each end of the relationship, without an interpretation of the model. */
    private static final Map<String, String> RELATIONSHIPS = Map.of(
            "ClassAggregation", "Aggregation: a hollow diamond at the target end.",
            "ClassBidirectional", "Association: a plain line.",
            "ClassComposition", "Composition: a filled diamond at the target end.",
            "ClassDependency", "Dependency: a dashed line with an arrow at the target end.",
            "ClassInheritance", "Inheritance: a hollow triangle at the target end.",
            "ClassRealization", "Realization: a dashed line with a hollow triangle at the target end.",
            "ClassUnidirectional", "Directed association: an arrow at the target end.");

    @Override
    public Set<ItemKind> kinds() {
        return Set.of(MODEL);
    }

    @Override
    public String normalizer() {
        return NORMALIZER;
    }

    @Override
    public SnapshotIndex index(byte[] normalized) {
        if (normalized.length > MAX_BYTES) throw new SnapshotRefusedException(TOO_LARGE);
        JsonNode root = readTree(normalized);
        if (!root.findValues("writeToken").isEmpty()) throw new SnapshotRefusedException(CONTAINS_CREDENTIAL);
        JsonNode version = root.path("version");
        if (!version.isString() || !VERSION.matcher(version.stringValue()).matches())
            throw new SnapshotRefusedException(UNSUPPORTED_VERSION);
        // In Apollon Standalone the diagram id reads the live diagram, so it is a share token and is never stored.
        if (root.has("id")) throw new SnapshotRefusedException(CONTAINS_CREDENTIAL);
        requireKeys(root, ROOT_KEYS);
        if (root.has("assessments")) {
            var assessments = root.path("assessments");
            if (!assessments.isObject() || !assessments.isEmpty())
                throw new SnapshotRefusedException(CONTAINS_ASSESSMENTS);
        }
        String diagram = string(root, "type");
        if (!diagram.equals("ClassDiagram"))
            throw new SnapshotRefusedException(DIAGRAM_TYPES.contains(diagram) ? UNSUPPORTED_CONTENT : MALFORMED);
        string(root, "title");
        checkInteractive(root);

        JsonNode nodes = array(root, "nodes");
        JsonNode edges = array(root, "edges");
        if (nodes.size() + edges.size() > MAX_ELEMENTS) throw new SnapshotRefusedException(TOO_LARGE);

        var byId = new LinkedHashMap<String, ModelNode>();
        for (JsonNode node : nodes) {
            var read = readNode(node);
            if (byId.putIfAbsent(read.id(), read) != null) throw new SnapshotRefusedException(MALFORMED);
        }
        checkParents(byId);
        var projection = new Projection();
        for (var node : byId.values()) node.project(byId, projection);
        for (JsonNode edge : edges) projectEdge(edge, byId, projection);
        return new SnapshotIndex(projection.elements, List.of());
    }

    @SuppressWarnings("PMD.PreserveStackTrace") // The parser's message can quote the submitted document.
    private static JsonNode readTree(byte[] normalized) {
        try {
            return JSON.readTree(normalized);
        } catch (JacksonException e) {
            throw new SnapshotRefusedException(MALFORMED);
        }
    }

    private record ModelNode(
            String id,
            String kind,
            String noun,
            String name,
            String quotedName,
            @Nullable String parentId,
            JsonNode data) {
        void project(Map<String, ModelNode> nodes, Projection projection) {
            @Nullable ModelNode parent = parentId == null ? null : requireNode(nodes, parentId);
            String firstLine = noun + " " + quotedName;
            List<String> text = parent == null ? List.of(firstLine) : List.of(firstLine, "Inside " + parent.quotedName);
            projection.add(id, kind, name, parentId, text);
            projectMembers("attributes", "Attribute", projection);
            projectMembers("methods", "Method", projection);
        }

        private void projectMembers(String key, String member, Projection projection) {
            if (!data.has(key)) return;
            String owner = " of " + noun.toLowerCase(Locale.ROOT) + " " + quotedName + ": ";
            String memberKind = "uml." + member.toLowerCase(Locale.ROOT);
            for (JsonNode row : array(data, key)) {
                requireKeys(row, MEMBER_KEYS);
                checkStyle(row);
                String label = string(row, "name");
                String description = optionalBoolean(row, "isAbstract") ? "Abstract method" : member;
                projection.add(string(row, "id"), memberKind, label, id, List.of(description + owner + quoted(label)));
            }
        }
    }

    private static ModelNode readNode(JsonNode node) {
        requireKeys(node, NODE_KEYS);
        String type = string(node, "type");
        boolean pack = type.equals("package");
        if (!pack && !type.equals("class")) throw new SnapshotRefusedException(UNSUPPORTED_CONTENT);
        JsonNode data = node.path("data");
        requireKeys(data, NODE_DATA_KEYS);
        checkStyle(data);
        checkGeometry(node.path("position"), POINT_KEYS);
        requireNumber(node, "width");
        requireNumber(node, "height");
        if (node.has("measured")) checkGeometry(node.path("measured"), SIZE_KEYS);
        String name = string(data, "name");
        boolean abstractClass = optionalBoolean(data, "isAbstract");
        String noun = switch (optionalString(data, "stereotype")) {
            case "" -> pack ? "Package" : abstractClass ? "Abstract class" : "Class";
            case "interface" -> "Interface";
            case "enumeration" -> "Enumeration";
            default -> throw new SnapshotRefusedException(MALFORMED);
        };
        @Nullable String parent = node.has("parentId") ? string(node, "parentId") : null;
        return new ModelNode(
                string(node, "id"), pack ? "uml.package" : "uml.class", noun, name, quoted(name), parent, data);
    }

    private static void checkParents(Map<String, ModelNode> nodes) {
        var rooted = new HashSet<String>();
        for (var node : nodes.values()) {
            var path = new HashSet<String>();
            @Nullable String at = node.id;
            while (at != null && !rooted.contains(at)) {
                if (!path.add(at)) throw new SnapshotRefusedException(MALFORMED);
                at = requireNode(nodes, at).parentId;
            }
            rooted.addAll(path);
        }
    }

    private static ModelNode requireNode(Map<String, ModelNode> nodes, String id) {
        @Nullable ModelNode node = nodes.get(id);
        if (node == null) throw new SnapshotRefusedException(MALFORMED);
        return node;
    }

    private static void projectEdge(JsonNode edge, Map<String, ModelNode> nodes, Projection projection) {
        requireKeys(edge, EDGE_KEYS);
        @Nullable String drawn = RELATIONSHIPS.get(string(edge, "type"));
        if (drawn == null) throw new SnapshotRefusedException(UNSUPPORTED_CONTENT);
        JsonNode data = edge.path("data");
        requireKeys(data, EDGE_DATA_KEYS);
        checkStyle(data);
        checkEdgeLayout(data);
        // The 3.x client converter writes an empty messages array even on class relationships.
        JsonNode messages = data.path("messages");
        if (!messages.isMissingNode() && !(messages.isArray() && messages.isEmpty()))
            throw new SnapshotRefusedException(UNKNOWN_FIELD);
        string(edge, "sourceHandle");
        string(edge, "targetHandle");
        var source = requireNode(nodes, string(edge, "source"));
        var target = requireNode(nodes, string(edge, "target"));
        String label = optionalString(data, "label");
        var text = new ArrayList<String>(4);
        text.add("Relationship from " + source.quotedName + " to " + target.quotedName + ". " + drawn);
        text.add(end("Source", source, data, "source"));
        text.add(end("Target", target, data, "target"));
        if (!label.isEmpty()) text.add("Label " + quoted(label));
        projection.add(
                string(edge, "id"),
                "uml.relationship",
                label.isEmpty() ? source.name + " to " + target.name : label,
                null,
                text);
    }

    private static String end(String side, ModelNode node, JsonNode data, String prefix) {
        return side + " end " + node.quotedName
                + ": multiplicity " + written(optionalString(data, prefix + "Multiplicity"))
                + ", role " + written(optionalString(data, prefix + "Role")) + ".";
    }

    private static String written(String value) {
        return value.isEmpty() ? "not written" : quoted(value);
    }

    private static void checkGeometry(JsonNode geometry, Set<String> keys) {
        requireKeys(geometry, keys);
        for (String key : keys) requireNumber(geometry, key);
    }

    private static void checkEdgeLayout(JsonNode data) {
        if (data.has("points")) {
            for (JsonNode point : array(data, "points")) checkGeometry(point, POINT_KEYS);
        }
        for (String key : List.of("sourceAnchor", "targetAnchor")) {
            if (!data.has(key)) continue;
            JsonNode anchor = data.path(key);
            requireKeys(anchor, ANCHOR_KEYS);
            string(anchor, "side");
            requireNumber(anchor, "ratio");
        }
        optionalBoolean(data, "isManuallyLayouted");
    }

    private static void checkInteractive(JsonNode root) {
        if (!root.has("interactive")) return;
        JsonNode interactive = root.path("interactive");
        requireKeys(interactive, INTERACTIVE_KEYS);
        for (String key : INTERACTIVE_KEYS) {
            JsonNode entries = interactive.path(key);
            if (!entries.isObject()) throw new SnapshotRefusedException(MALFORMED);
            for (JsonNode value : entries) {
                if (!value.isBoolean()) throw new SnapshotRefusedException(MALFORMED);
            }
        }
    }

    private static void checkStyle(JsonNode data) {
        for (String key : List.of("fillColor", "strokeColor", "textColor")) optionalString(data, key);
        if (data.has("tags")) {
            for (JsonNode tag : array(data, "tags")) {
                if (!tag.isString()) throw new SnapshotRefusedException(MALFORMED);
            }
        }
    }

    private static void requireKeys(JsonNode node, Set<String> allowed) {
        if (!node.isObject()) throw new SnapshotRefusedException(MALFORMED);
        for (String key : node.propertyNames()) {
            if (!allowed.contains(key))
                throw new SnapshotRefusedException(
                        ASSESSMENT_KEYS.contains(key) ? CONTAINS_ASSESSMENTS : UNKNOWN_FIELD);
        }
    }

    private static JsonNode array(JsonNode node, String key) {
        JsonNode value = node.path(key);
        if (!value.isArray()) throw new SnapshotRefusedException(MALFORMED);
        return value;
    }

    private static void requireNumber(JsonNode node, String key) {
        JsonNode value = node.path(key);
        // An integer outside a long is refused before any conversion: the conversion's own error quotes the number.
        if (!value.isNumber()
                || (value.isIntegralNumber() ? !value.canConvertToLong() : !Double.isFinite(value.doubleValue())))
            throw new SnapshotRefusedException(MALFORMED);
    }

    private static boolean optionalBoolean(JsonNode node, String key) {
        JsonNode value = node.path(key);
        if (value.isMissingNode()) return false;
        if (!value.isBoolean()) throw new SnapshotRefusedException(MALFORMED);
        return value.booleanValue();
    }

    private static String optionalString(JsonNode node, String key) {
        return node.has(key) ? string(node, key) : "";
    }

    private static String string(JsonNode node, String key) {
        JsonNode value = node.path(key);
        if (!value.isString()) throw new SnapshotRefusedException(MALFORMED);
        String text = value.stringValue();
        // PostgreSQL cannot store a NUL or a lone surrogate.
        if (text.codePoints().anyMatch(c -> c == 0 || (c >= Character.MIN_SURROGATE && c <= Character.MAX_SURROGATE)))
            throw new SnapshotRefusedException(MALFORMED);
        return text;
    }

    /** JSON quotes keep a name on one citable line. Escape the Unicode line separators that JSON allows literally. */
    private static String quoted(String value) {
        return JSON.writeValueAsString(value)
                .replace("\u0085", "\\u0085")
                .replace("\u2028", "\\u2028")
                .replace("\u2029", "\\u2029");
    }

    private static final class Projection {
        private final List<SnapshotIndex.Element> elements = new ArrayList<>();
        private final Set<String> ids = new HashSet<>();
        private long bytes;

        void add(String id, String kind, String label, @Nullable String parentId, List<String> text) {
            if (id.isEmpty() || id.length() > SnapshotIndex.Element.MAX_ID_LENGTH || !ids.add(id))
                throw new SnapshotRefusedException(MALFORMED);
            long elementBytes = text.size() - 1L;
            for (String line : text) elementBytes += line.getBytes(StandardCharsets.UTF_8).length;
            bytes += elementBytes;
            if (ids.size() > MAX_ELEMENTS || elementBytes > MAX_BYTES || bytes > MAX_TEXT_BYTES)
                throw new SnapshotRefusedException(TOO_LARGE);
            elements.add(new SnapshotIndex.Element(id, kind, label, parentId, text));
        }
    }
}
