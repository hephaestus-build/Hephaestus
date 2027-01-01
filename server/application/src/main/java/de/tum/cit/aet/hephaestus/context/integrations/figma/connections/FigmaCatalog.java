package de.tum.cit.aet.hephaestus.context.integrations.figma.connections;

import de.tum.cit.aet.hephaestus.context.connections.integrations.SyncRun;
import de.tum.cit.aet.hephaestus.context.integrations.figma.connections.FigmaApi.Failure;
import de.tum.cit.aet.hephaestus.context.integrations.figma.connections.FigmaApi.Reason;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import tools.jackson.databind.JsonNode;

/** Folder membership and file metadata are separate facts in Figma. */
public final class FigmaCatalog {
    private FigmaCatalog() {}

    public record File(String scope, String key, String name, String editor, String version, Instant touched) {
        public String id() {
            return scope + "/" + key;
        }

        @Override
        public String toString() {
            return "File";
        }
    }

    public record Selection(String name, List<String> keys) {
        public Selection {
            keys = List.copyOf(keys);
        }
    }

    /** The name is absent when Figma no longer has the selected file or folder. */
    public record Listing(Optional<String> name, List<File> files) {
        public Listing {
            files = List.copyOf(files);
        }
    }

    public static String scope(String value) {
        if (!value.matches("(file|folder):[A-Za-z0-9_-]{1,128}"))
            throw new IllegalArgumentException("Invalid Figma selection");
        return value;
    }

    private static String required(JsonNode object, String field) {
        var value = object.path(field);
        if (!value.isString() || value.asString().isBlank()) throw new Failure(Reason.UNAVAILABLE);
        return value.asString();
    }

    public static File metadata(String scope, String key, JsonNode response) {
        var file = response.path("file");
        try {
            return new File(
                    scope,
                    FigmaApi.key(key),
                    required(file, "name"),
                    required(file, "editorType"),
                    FigmaApi.key(required(file, "version")),
                    Instant.parse(required(file, "last_touched_at")));
        } catch (IllegalArgumentException | DateTimeParseException _) {
            throw new Failure(Reason.UNAVAILABLE);
        }
    }

    public static Selection select(
            String scope, Function<String, JsonNode> metadata, Function<String, JsonNode> folders) {
        String id = scope(scope).split(":", 2)[1];
        if (scope.startsWith("file:"))
            return new Selection(metadata(scope, id, metadata.apply(id)).name(), List.of(id));
        var folder = folders.apply(id);
        if (!folder.path("files").isArray()) throw new Failure(Reason.UNAVAILABLE);
        var keys = new HashSet<String>();
        for (var entry : folder.path("files")) {
            if (!keys.add(FigmaApi.key(required(entry, "key")))) throw new Failure(Reason.UNAVAILABLE);
        }
        return new Selection(required(folder, "name"), keys.stream().sorted().toList());
    }

    public static SyncRun.Page<Listing> page(
            String scope, Function<String, JsonNode> metadata, Function<String, JsonNode> folders) {
        var files = new ArrayList<File>();
        Optional<String> name = Optional.empty();
        try {
            if (scope(scope).startsWith("file:")) {
                String key = scope.substring(5);
                var file = metadata(scope, key, metadata.apply(key));
                name = Optional.of(file.name());
                files.add(file);
            } else {
                var folder = select(scope, metadata, folders);
                name = Optional.of(folder.name());
                for (String key : folder.keys()) {
                    try {
                        files.add(metadata(scope, key, metadata.apply(key)));
                    } catch (Failure failed) {
                        if (failed.reason() != Reason.MISSING) throw failed;
                    }
                }
            }
        } catch (Failure failed) {
            if (failed.reason() != Reason.MISSING) throw failed;
        }
        return new SyncRun.Page<>(files.stream().map(File::id).toList(), Optional.empty(), new Listing(name, files));
    }

    public static SyncRun.Answer<File> recheck(
            String id, Function<String, JsonNode> metadata, Function<String, JsonNode> folders) {
        String scope = scope(id.split("/", 2)[0]);
        String key = FigmaApi.key(id.substring(scope.length() + 1));
        try {
            if (scope.startsWith("folder:")
                    && !select(scope, metadata, folders).keys().contains(key)) return new SyncRun.Gone<>(id);
            if (scope.startsWith("file:") && !scope.equals("file:" + key)) throw new IllegalArgumentException();
            return new SyncRun.Found<>(id, metadata(scope, key, metadata.apply(key)));
        } catch (Failure failed) {
            if (failed.reason() == Reason.MISSING) return new SyncRun.Gone<>(id);
            throw failed;
        }
    }
}
