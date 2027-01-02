package de.tum.cit.aet.hephaestus.context.evidence.pin;

import de.tum.cit.aet.hephaestus.context.entities.items.SourceKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.evidence.PinnedSources;
import de.tum.cit.aet.hephaestus.context.evidence.WorkTools;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import tools.jackson.databind.node.ObjectNode;

/** EvidenceService verifies the sender and manifest before and after each read. A submission has no connection. */
final class SubmittedBoard {
    private SubmittedBoard() {}

    static WorkTools.Answer open(PinnedSources.Access access, PinnedRead work, String operation, ObjectNode input) {
        var snapshot = work.snapshot();
        if (!access.audience().equals("BOARD")
                || access.accountId() <= 0
                || !snapshot.accounts().contains(access.accountId())
                || !work.pin().required("work").equals(input.path("item"))
                || (input.has("version") && !work.pin().required("revision").equals(input.path("version"))))
            return gap("refused");
        var part = input.path("partType").asString("");
        var cursor = input.path("cursor").asString("0");
        if (!operation.equals("open")
                || !Set.of("record", "node").contains(part)
                || !Set.of("item", "partType", "version", "cursor").containsAll(input.propertyNames())
                || !cursor.matches("0|[1-9][0-9]{0,8}")) return gap("unsupported");
        if (snapshot.sections().size() != 1) return gap("unavailable");
        var record = snapshot.sections().getFirst();
        if (!record.scope().equals("record")
                || !Set.of("complete", "partial").contains(record.status())
                || record.entries().isEmpty()) return gap("unavailable");
        int start = Integer.parseInt(cursor);
        if (start >= record.entries().size()) return gap("unsupported");
        var manifest = UUID.fromString(work.pin().at("/manifest/id").asString());
        var board = new ItemKind(ItemKind.CAPTURED_BOARD);
        var result = EvidenceService.JSON
                .createObjectNode()
                .put("state", "opened")
                .put("kind", board.value())
                .put("common", board.common())
                .put("item", EvidenceQuery.text(work.pin(), "work"))
                .put("partType", part)
                .put("version", snapshot.revision())
                .put("evidence", manifest.toString())
                .put(
                        "instructions",
                        "The sender shared these elements in reading order. The selection has no pictures.")
                .put("filterHelp", "");
        result.putObject("partTypes").put("node", "Design in reading order").put("record", "Submitted elements");
        result.putObject("relations");
        var content = result.putArray("content");
        int remaining = 32 * 1024;
        for (int i = start; i < record.entries().size(); i++) {
            var entry = record.entries().get(i);
            if (!entry.kind().equals(SourceKind.BOARD_ELEMENTS)
                    || !snapshot.revision().equals(entry.revision())) return gap("refused");
            if (content.size() == 25 || entry.text().length() > remaining) {
                if (content.isEmpty()) return gap("too_large");
                result.put("cursor", Integer.toString(i)).put("gap", "incomplete");
                break;
            }
            content.addObject()
                    .put("partType", part)
                    .put("partKey", entry.source())
                    .put("version", snapshot.revision())
                    .put("format", "text")
                    .put("content", entry.text());
            remaining -= entry.text().length();
        }
        if (record.status().equals("partial")) result.put("gap", "incomplete");
        var source = part.equals("record") ? SourceKind.BOARD_ELEMENTS : SourceKind.DESIGN_CONTENT;
        return new WorkTools.Answer(result, List.of(), source, Optional.of(manifest));
    }

    private static WorkTools.Answer gap(String reason) {
        return new WorkTools.Answer(
                EvidenceService.JSON.createObjectNode().put("state", "gap").put("reason", reason), List.of());
    }
}
