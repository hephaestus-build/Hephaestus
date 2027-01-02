package de.tum.cit.aet.hephaestus.context.integrations.figma.entities.items.adapter;

import static de.tum.cit.aet.hephaestus.context.entities.items.spi.EvidenceReader.plain;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.FigJamSectionDTO;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.FigJamSectionDTO.Bounds;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.FigJamSectionDTO.Element;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SnapshotRefusal;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SnapshotRefusedException;
import de.tum.cit.aet.hephaestus.context.integrations.figma.entities.items.adapter.SubmittedBoard.Look;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

/** Only the submitting member sees layout and displayed labels. The practice index uses the note text. */
final class FigJamLayout {
    private static final Set<String> BOX = Set.of("x", "y", "width", "height");
    private static final Pattern RGB = Pattern.compile("#[0-9A-Fa-f]{6}");

    private FigJamLayout() {}

    static void check(JsonNode node) {
        var box = node.path("bounds");
        if (node.has("bounds")) {
            if (!box.isObject() || !BOX.equals(Set.copyOf(box.propertyNames()))) throw malformed();
            for (var key : BOX) {
                var value = box.path(key);
                if (!value.isNumber() || !(Math.abs(value.doubleValue()) <= 1e9)) throw malformed();
            }
            if (box.path("width").doubleValue() < 0 || box.path("height").doubleValue() < 0) throw malformed();
        }
        var color = node.path("color");
        if (node.has("color")
                && (!color.isString() || !RGB.matcher(color.stringValue()).matches())) throw malformed();
        var label = node.path("displayedAuthor");
        if (node.has("displayedAuthor")
                && (!label.isString()
                        || label.stringValue().isBlank()
                        || label.stringValue().length() > 256
                        || label.stringValue().chars().anyMatch(Character::isISOControl))) throw malformed();
    }

    private static SnapshotRefusedException malformed() {
        return new SnapshotRefusedException(SnapshotRefusal.MALFORMED);
    }

    private static @Nullable Bounds bounds(JsonNode node) {
        var box = node.path("bounds");
        if (!box.isObject()) return null;
        return new Bounds(
                box.path("x").doubleValue(),
                box.path("y").doubleValue(),
                box.path("width").doubleValue(),
                box.path("height").doubleValue());
    }

    static Map<String, Look> looks(JsonNode elements) {
        var looks = new HashMap<String, Look>();
        for (var node : elements)
            looks.put(node.path("id").stringValue(), new Look(bounds(node), color(node), author(node)));
        return Map.copyOf(looks);
    }

    private static @Nullable String color(JsonNode node) {
        return node.has("color") ? node.path("color").stringValue() : null;
    }

    private static @Nullable String author(JsonNode node) {
        return node.has("displayedAuthor") ? plain(node.path("displayedAuthor").stringValue()) : null;
    }

    static List<FigJamSectionDTO> sections(JsonNode elements) {
        var notes = new HashMap<String, List<Element>>();
        var standalone = new ArrayList<Element>();
        for (var node : elements) {
            var kind = node.path("kind").stringValue();
            if (!"sticky".equals(kind) && !"shape".equals(kind) && !"text".equals(kind)) continue;
            var parent = node.path("parent");
            var group = parent.isNull()
                    ? standalone
                    : notes.computeIfAbsent(parent.stringValue(), ignored -> new ArrayList<>());
            group.add(new Element(
                    node.path("id").stringValue(),
                    kind,
                    plain(node.path("text").stringValue()),
                    author(node),
                    color(node),
                    bounds(node)));
        }
        var result = new ArrayList<FigJamSectionDTO>();
        for (var node : elements) {
            if (!"section".equals(node.path("kind").stringValue())) continue;
            String id = node.path("id").stringValue();
            result.add(section(
                    plain(node.path("name").stringValue()), id, bounds(node), notes.getOrDefault(id, List.of())));
        }
        if (!standalone.isEmpty()) result.add(section(null, null, null, standalone));
        return List.copyOf(result);
    }

    private static FigJamSectionDTO section(
            @Nullable String title, @Nullable String id, @Nullable Bounds box, List<Element> notes) {
        return new FigJamSectionDTO(title, notes.stream().map(Element::text).toList(), id, box, List.copyOf(notes));
    }
}
