package de.tum.cit.aet.hephaestus.context.integrations.figma.entities.items;

import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemContent.Format;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemContent.Part;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemContent.PartRef;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts;
import de.tum.cit.aet.hephaestus.context.connections.integrations.PartList;
import de.tum.cit.aet.hephaestus.context.connections.integrations.PartType;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.ReadClient;
import de.tum.cit.aet.hephaestus.context.integrations.figma.connections.FigmaApi;
import de.tum.cit.aet.hephaestus.context.integrations.figma.connections.FigmaApi.Failure;
import de.tum.cit.aet.hephaestus.context.integrations.figma.connections.FigmaApi.Node;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.TreeMap;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

/** Each node of a Figma file is a part with the ID that Figma gives it. The ID stays when the node moves. */
final class FigmaFileContent {
    private FigmaFileContent() {}

    static String required(JsonNode object, String field) {
        var value = object.path(field);
        if (!value.isString() || value.asString().isBlank()) throw new Failure(FigmaApi.Reason.UNAVAILABLE);
        return value.asString();
    }

    static String text(JsonNode object, String field) {
        var value = object.path(field);
        return value.isString() ? value.asString() : "";
    }

    static JsonNode node(ReadClient client, Node requested) {
        var response = client.send(FigmaApi.NODE, requested);
        if (response.has("version") && !requested.version().equals(required(response, "version")))
            throw new Failure(FigmaApi.Reason.UNAVAILABLE);
        var found = response.path("nodes").path(requested.id());
        if (found.isNull()) throw new Failure(FigmaApi.Reason.MISSING);
        if (!requested.id().equals(required(found.path("document"), "id")))
            throw new Failure(FigmaApi.Reason.UNAVAILABLE);
        return found;
    }

    /** The node and each node inside it, in reading order. Each is a part, inside the node around it. */
    static List<Part> inside(ReadClient client, Node requested) {
        var found = node(client, requested);
        var document = found.path("document");
        if (!document.path("visible").asBoolean(true)) throw new Failure(FigmaApi.Reason.REFUSED);
        var parts = new ArrayList<Part>();
        describe(document, found.path("components"), requested.version(), null, parts, 0);
        return parts;
    }

    static ItemParts.Gap gap(Failure failure) {
        return switch (failure.reason()) {
            case MISSING, UNAVAILABLE -> ItemParts.Gap.UNAVAILABLE;
            case REFUSED -> ItemParts.Gap.REFUSED;
            case TOO_LARGE -> ItemParts.Gap.TOO_LARGE;
        };
    }

    /** Each visible node of the file as far as Figma answered, in reading order. The file itself is no node. */
    static PartList nodes(JsonNode file) {
        var parts = new ArrayList<Part>();
        String version = required(file, "version");
        for (var page : children(file.path("document")))
            describe(page, file.path("components"), version, null, parts, 0);
        return new PartList(parts, Optional.empty());
    }

    private static JsonNode children(JsonNode node) {
        var children = node.path("children");
        if (!children.isMissingNode() && !children.isArray()) throw new Failure(FigmaApi.Reason.UNAVAILABLE);
        return children;
    }

    private static void describe(
            JsonNode node, JsonNode components, String version, @Nullable PartRef parent, List<Part> parts, int depth) {
        if (depth > 100 || parts.size() >= 10000) throw new Failure(FigmaApi.Reason.TOO_LARGE);
        if (!node.path("visible").asBoolean(true)) return;
        String type = required(node, "type");
        String name = text(node, "name");
        String words = switch (type) {
            case "TEXT", "STICKY", "SHAPE_WITH_TEXT", "TABLE_CELL" -> text(node, "characters");
            case "CONNECTOR" -> text(node, "characters");
            default -> name;
        };
        var fields = new TreeMap<String, String>();
        fields.put("type", type);
        if (!name.isEmpty() && !name.equals(words)) fields.put("name", name);
        if (type.equals("CONNECTOR")) {
            fields.put("from", endpoint(node, "connectorStart"));
            fields.put("to", endpoint(node, "connectorEnd"));
        }
        if (type.equals("INSTANCE")) {
            String component = required(node, "componentId");
            fields.put("component", component);
            String of = text(components.path(component), "name");
            if (!of.isEmpty()) fields.put("componentName", of);
        }
        var ref = new PartRef(PartType.NODE, required(node, "id"));
        var part = new Part(PartType.NODE, ref.partKey(), version, Format.TEXT, words).fields(fields);
        parts.add(parent == null ? part : part.in(parent));
        for (var child : children(node)) describe(child, components, version, ref, parts, depth + 1);
    }

    private static String endpoint(JsonNode node, String end) {
        var endpoint = node.path(end);
        String id = text(endpoint, "endpointNodeId");
        return id.isEmpty() ? endpoint.path("position").toString() : id;
    }
}
