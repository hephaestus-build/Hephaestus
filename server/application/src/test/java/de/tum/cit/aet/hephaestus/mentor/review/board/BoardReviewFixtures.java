package de.tum.cit.aet.hephaestus.mentor.review.board;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Map;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * The journey and CI boards that the board review tests read. They are byte-identical copies
 * of LF-JANUARY's files. A copy that differs from its pin fails before any case reads it, and names the file: the file
 * and its pin change together, in one commit, after LF-JANUARY tells MENTOR-C.
 */
final class BoardReviewFixtures {
    /** SHA-256 of each file, first 16 hex digits, so that a changed copy fails here and not in a case. */
    static final Map<String, String> PINS = Map.of(
            "journey-v1.json", "9bbaffa939edf491",
            "journey-v2.json", "73109fd58337374a",
            "ci-v1.json", "001b5cc723287e88",
            "ci-v2.json", "707033c018bb645c");

    private BoardReviewFixtures() {}

    static JsonNode board(ObjectMapper mapper, String name) {
        return mapper.readTree(bytes(name));
    }

    /** The notes of one cell of a board, joined; empty for a cell with no note. */
    static String notes(JsonNode board, String cellId) {
        for (var cell : board.path("cells")) {
            if (cellId.equals(cell.path("id").asString())) {
                var notes = new StringBuilder();
                for (var note : cell.path("notes")) {
                    if (!notes.isEmpty()) notes.append(' ');
                    notes.append(note.asString());
                }
                return notes.toString();
            }
        }
        throw new AssertionError(cellId + " is not a cell of the board");
    }

    static byte[] bytes(String name) {
        var pin = PINS.get(name);
        if (pin == null) throw new AssertionError("board-review/" + name + " has no pin");
        byte[] bytes;
        try (InputStream in = BoardReviewFixtures.class.getResourceAsStream("/team-review/" + name)) {
            if (in == null) throw new AssertionError("board-review/" + name + " is missing");
            bytes = in.readAllBytes();
        } catch (IOException unreadable) {
            throw new UncheckedIOException(unreadable);
        }
        String digest;
        try {
            digest = HexFormat.of()
                    .formatHex(MessageDigest.getInstance("SHA-256").digest(bytes))
                    .substring(0, 16);
        } catch (NoSuchAlgorithmException absent) {
            throw new IllegalStateException(absent);
        }
        if (!digest.equals(pin)) {
            throw new AssertionError("board-review/" + name + " differs from its pin " + pin + " (" + digest + ")");
        }
        return bytes;
    }
}
