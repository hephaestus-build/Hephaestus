package de.tum.cit.aet.hephaestus.practices.version;

import de.tum.cit.aet.hephaestus.platform.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.practices.version.dto.DefinitionSlugs;
import de.tum.cit.aet.hephaestus.work.evidence.StrictJson;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * The files of a workflow package: {@code workflow.json} is its manifest, {@code workflow.ts} its entry point, and
 * {@code lib/<name>.ts} and {@code prompts/<name>.md} hold the rest.
 */
@Component
class WorkflowFiles {
    static final String FORMAT = "hephaestus.workflow/1";
    static final String MANIFEST = "workflow.json";
    static final String ENTRY = "workflow.ts";
    static final int MAX_FILES = 64;
    static final int MAX_STEPS = 64;
    static final int MAX_PRACTICES = 16;
    static final int MAX_PURPOSES = 16;
    private static final Set<String> STEP_KINDS = Set.of("WORKFLOW", "READ", "AGENT", "CODE");
    private static final int MAX_LABEL_LENGTH = 80;
    private static final int MAX_NAME_LENGTH = 128;
    private static final String FILE_NAME = "[A-Za-z0-9](?:[A-Za-z0-9_-]|\\.(?!\\.)){0,99}";
    private static final Pattern PATH =
            Pattern.compile("workflow\\.json|workflow\\.ts|lib/" + FILE_NAME + "\\.ts|prompts/" + FILE_NAME + "\\.md");
    private static final Pattern KEY = Pattern.compile(DefinitionSlugs.DEFINITION_PATTERN);

    private final JsonMapper json;

    WorkflowFiles(JsonMapper json) {
        // The stored file never changes, and the runner reads it too: a value that only Java converts would differ
        // there.
        this.json = StrictJson.configure(json.rebuild())
                .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
                .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                .build();
    }

    /** Files that passed every check, as they are stored: the digest is of exactly these texts. */
    record Checked(SortedMap<String, String> files, WorkflowManifest manifest, String digest) {}

    Checked check(Map<String, String> authored) {
        if (authored.size() > MAX_FILES) throw refused("Use at most " + MAX_FILES + " files in a package.");
        var files = new TreeMap<String, String>();
        var folded = new HashSet<String>();
        long total = 0;
        for (var file : authored.entrySet()) {
            var path = file.getKey();
            if (path == null || file.getValue() == null) throw refused("Give each file a path and a text.");
            if (!PATH.matcher(path).matches())
                throw refused("A package holds only " + MANIFEST + ", " + ENTRY
                        + ", lib/<name>.ts and prompts/<name>.md. Remove or rename the other files.");
            if (!folded.add(path.toLowerCase(Locale.ROOT)))
                throw refused("Rename " + path + ". Another file differs from it only in upper and lower case.");
            var text = file.getValue().replace("\r\n", "\n").replace('\r', '\n');
            if (!storable(text))
                throw refused("Remove the control characters and the invalid Unicode characters from " + path + ".");
            total += text.getBytes(StandardCharsets.UTF_8).length;
            files.put(path, text);
        }
        if (total > PracticeFiles.MAX_BYTES)
            throw refused("Keep a package within " + PracticeFiles.MAX_BYTES / 1024 + " KiB, with its practice.");
        var source = files.get(MANIFEST);
        if (source == null || !files.containsKey(ENTRY))
            throw refused("A package needs " + MANIFEST + " and " + ENTRY + ".");
        var manifest = manifest(source);
        check(manifest);
        checkChildren(manifest, files);
        return new Checked(Collections.unmodifiableSortedMap(files), manifest, digest(files));
    }

    WorkflowManifest manifest(String source) {
        var manifest = parsed(source);
        if (manifest == null)
            throw refused("Correct " + MANIFEST + ". It is not valid JSON, a field is missing or has a wrong value,"
                    + " or it has a duplicate or unknown field.");
        return manifest;
    }

    /** Null for a wrong manifest. The exception of the parser quotes the file, so it must not become a cause. */
    private @Nullable WorkflowManifest parsed(String source) {
        try {
            return json.readValue(source, WorkflowManifest.class);
        } catch (JacksonException | IllegalArgumentException | NullPointerException exception) {
            return null;
        }
    }

    private void check(WorkflowManifest manifest) {
        if (!FORMAT.equals(manifest.format()))
            throw refused("Set format to " + FORMAT + ". This server reads no other format.");
        line(manifest.name(), MAX_NAME_LENGTH, "name");
        if (manifest.steps().isEmpty() || manifest.steps().size() > MAX_STEPS)
            throw refused("List 1 to " + MAX_STEPS + " steps.");
        var names = new HashSet<String>();
        for (var step : manifest.steps()) {
            key(step.name(), "step name");
            if (!STEP_KINDS.contains(step.kind()))
                throw refused("Set the kind of step " + step.name() + " to WORKFLOW, READ, AGENT or CODE.");
            if (!names.add(step.name())) throw refused("List the step " + step.name() + " only once.");
            line(step.label(), MAX_LABEL_LENGTH, "label of the step " + step.name());
        }
        if (manifest.practices().isEmpty() || manifest.practices().size() > MAX_PRACTICES)
            throw refused("Name 1 to " + MAX_PRACTICES + " practices.");
        manifest.practices().forEach((key, practice) -> {
            key(key, "practice key");
            distinctKeys(practice.modelPurposes(), key);
        });
    }

    /** Each child workflow names its program, and only a child workflow does. */
    private static void checkChildren(WorkflowManifest manifest, Map<String, String> files) {
        for (var step : manifest.steps()) {
            var program = step.file();
            if (!"WORKFLOW".equals(step.kind())) {
                if (program != null)
                    throw refused("Remove file from the step " + step.name() + ". Only a WORKFLOW step has one.");
                continue;
            }
            if (program == null || !program.startsWith("lib/") || !files.containsKey(program))
                throw refused("Set file of the step " + step.name()
                        + " to a lib/<name>.ts of this package. It is the program of the child workflow.");
        }
    }

    private static void distinctKeys(Collection<String> purposes, String practice) {
        if (purposes.size() > MAX_PURPOSES)
            throw refused("Name at most " + MAX_PURPOSES + " model purposes for the practice " + practice + ".");
        purposes.forEach(purpose -> key(purpose, "model purpose"));
        if (new HashSet<>(purposes).size() != purposes.size())
            throw refused("Name each model purpose of the practice " + practice + " only once.");
    }

    /** Whether the text is a key of a package, a step, a practice or a model purpose. */
    static boolean isKey(@Nullable String value) {
        return value != null
                && value.length() <= DefinitionSlugs.MAX_LENGTH
                && KEY.matcher(value).find();
    }

    private static void key(@Nullable String value, String field) {
        if (!isKey(value))
            throw refused("Write each " + field + " in lowercase letters, digits and single hyphens, with at most "
                    + DefinitionSlugs.MAX_LENGTH + " characters.");
    }

    private static void line(String value, int max, String field) {
        if (value.isBlank()
                || value.length() > max
                || !storable(value)
                || value.indexOf('\n') >= 0
                || value.indexOf('\t') >= 0)
            throw refused("Use 1 to " + max + " characters on one line for the " + field + ".");
    }

    /**
     * Whether jsonb holds the text: no NUL character and no half of a surrogate pair. Of the other control characters
     * only a tab and a line end are left. jsonb writes the rest with six bytes, which can exceed the check of the table.
     */
    static boolean storable(String text) {
        return text.chars().noneMatch(c -> Character.isISOControl(c) && c != '\n' && c != '\t')
                && StandardCharsets.UTF_8.newEncoder().canEncode(text);
    }

    /** For each file in path order: the byte length of the path, a colon and the path, then the same for the text. */
    static String digest(SortedMap<String, String> files) {
        try {
            var sha = MessageDigest.getInstance("SHA-256");
            files.forEach((path, text) -> {
                add(sha, path);
                add(sha, text);
            });
            return HexFormat.of().formatHex(sha.digest());
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private static void add(MessageDigest sha, String value) {
        var bytes = value.getBytes(StandardCharsets.UTF_8);
        sha.update((bytes.length + ":").getBytes(StandardCharsets.UTF_8));
        sha.update(bytes);
    }

    private static InvalidInputException refused(String message) {
        return new InvalidInputException(message);
    }
}
