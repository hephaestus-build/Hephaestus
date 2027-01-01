package de.tum.cit.aet.hephaestus.context.integrations.figma.entities.items;

import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemContent;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemContent.Kind;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemContent.Part;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.ReadClient;
import de.tum.cit.aet.hephaestus.context.integrations.figma.connections.FigmaApi;
import de.tum.cit.aet.hephaestus.context.integrations.figma.connections.FigmaApi.Failure;
import de.tum.cit.aet.hephaestus.context.integrations.figma.connections.FigmaApi.Node;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import tools.jackson.databind.JsonNode;

/** The page list stops at depth two. A request for content or a specific frame opens the text in detail. */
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

    static ItemParts.Content frame(ReadClient client, String item, Node requested, boolean picture) {
        var found = node(client, requested);
        var parts = new ArrayList<Part>();
        var document = found.path("document");
        if (!document.path("visible").asBoolean(true)) throw new Failure(FigmaApi.Reason.REFUSED);
        if (picture) {
            parts.add(new Part(
                    requested.id(), Kind.IMAGE, required(document, "type") + " " + text(document, "name"), List.of()));
        } else {
            describe(document, found.path("components"), parts, 0, false);
        }
        return new ItemParts.Content(new ItemContent(item, requested.version(), parts), Set.of(), Optional.empty());
    }

    static ItemParts.Gap gap(Failure failure) {
        return switch (failure.reason()) {
            case MISSING, UNAVAILABLE -> ItemParts.Gap.UNAVAILABLE;
            case REFUSED -> ItemParts.Gap.REFUSED;
            case TOO_LARGE -> ItemParts.Gap.TOO_LARGE;
        };
    }

    static ItemContent pages(String item, JsonNode file) {
        var parts = new ArrayList<Part>();
        describe(file.path("document"), file.path("components"), parts, 0, false);
        return new ItemContent(item, required(file, "version"), parts);
    }

    static ItemContent content(String item, JsonNode file) {
        var parts = new ArrayList<Part>();
        describe(file.path("document"), file.path("components"), parts, 0, true);
        return new ItemContent(item, required(file, "version"), parts);
    }

    private static void describe(JsonNode node, JsonNode components, List<Part> parts, int depth, boolean contentOnly) {
        if (depth > 100 || parts.size() >= 10000) throw new Failure(FigmaApi.Reason.TOO_LARGE);
        if (!node.path("visible").asBoolean(true)) return;
        String id = required(node, "id");
        String type = required(node, "type");
        String name = text(node, "name");
        String value = switch (type) {
            case "TEXT", "STICKY", "SHAPE_WITH_TEXT", "TABLE_CELL" -> text(node, "characters");
            case "CONNECTOR" ->
                endpoint(node, "connectorStart") + " → " + endpoint(node, "connectorEnd") + " "
                        + text(node, "characters");
            case "INSTANCE" -> {
                String component = required(node, "componentId");
                yield name + " · " + component + " " + text(components.path(component), "name");
            }
            default -> name;
        };
        Kind kind = switch (type) {
            case "FRAME", "SECTION", "CANVAS", "COMPONENT", "INSTANCE" -> Kind.FRAME;
            case "TABLE", "TABLE_CELL" -> Kind.TABLE;
            default -> Kind.TEXT;
        };
        if (!contentOnly || (!type.equals("DOCUMENT") && !type.equals("CANVAS"))) {
            if (kind == Kind.FRAME && !FigmaApi.isNodeId(id)) kind = Kind.TEXT;
            parts.add(new Part(id, kind, "  ".repeat(depth) + type + " " + value, List.of()));
        }
        var children = node.path("children");
        if (!children.isMissingNode() && !children.isArray()) throw new Failure(FigmaApi.Reason.UNAVAILABLE);
        for (var child : children) describe(child, components, parts, depth + 1, contentOnly);
    }

    private static String endpoint(JsonNode node, String end) {
        var endpoint = node.path(end);
        String id = text(endpoint, "endpointNodeId");
        return id.isEmpty() ? endpoint.path("position").toString() : id;
    }
}
