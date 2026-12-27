package de.tum.cit.aet.hephaestus.practices.version;

import de.tum.cit.aet.hephaestus.platform.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.practices.contract.ReadNeed;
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
import java.util.Objects;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.core.JsonParser;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.ValueDeserializer;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.module.SimpleModule;

/**
 * The files of a workflow package: {@code workflow.json} is its manifest, {@code workflow.ts} its entry point, and
 * {@code lib/<name>.ts} and {@code prompts/<name>.md} hold the rest.
 */
@Component
class WorkflowFiles {
    static final String FORMAT = "hephaestus.workflow/1";
    static final String MANIFEST = "workflow.json";
    static final String ENTRY = "workflow.ts";
    static final int MAX_FILE_BYTES = 128 * 1024;
    static final int MAX_PACKAGE_BYTES = 256 * 1024;
    static final int MAX_FILES = 64;
    static final int MAX_STEPS = 64;
    static final int MAX_PRACTICES = 16;
    static final int MAX_PURPOSES = 16;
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
                .addModule(new SimpleModule().addDeserializer(ReadNeed.class, new ExactNeed()))
                .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
                .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                .enable(DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES)
                .enable(DeserializationFeature.FAIL_ON_NULL_CREATOR_PROPERTIES)
                .build();
    }

    /** Jackson takes the name of an enum value also with space around it. */
    private static final class ExactNeed extends ValueDeserializer<ReadNeed> {
        @Override
        public ReadNeed deserialize(JsonParser parser, DeserializationContext context) {
            return ReadNeed.valueOf(parser.getString());
        }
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
            int bytes = text.getBytes(StandardCharsets.UTF_8).length;
            if (bytes > MAX_FILE_BYTES) throw refused("Keep " + path + " under " + MAX_FILE_BYTES / 1024 + " KiB.");
            total += bytes;
            files.put(path, text);
        }
        if (total > MAX_PACKAGE_BYTES)
            throw refused("Keep a package under " + MAX_PACKAGE_BYTES / 1024 + " KiB in total.");
        var source = files.get(MANIFEST);
        if (source == null || !files.containsKey(ENTRY))
            throw refused("A package needs " + MANIFEST + " and " + ENTRY + ".");
        var manifest = manifest(source);
        check(manifest);
        return new Checked(Collections.unmodifiableSortedMap(files), manifest, digest(files));
    }

    WorkflowManifest manifest(String source) {
        try {
            return Objects.requireNonNull(json.readValue(source, WorkflowManifest.class));
        } catch (JacksonException | IllegalArgumentException | NullPointerException exception) {
            throw new InvalidInputException(
                    "Correct " + MANIFEST + ". It is not valid JSON, a field is missing or has a wrong value,"
                            + " or it has a duplicate or unknown field.",
                    exception);
        }
    }

    private static void check(WorkflowManifest manifest) {
        if (!FORMAT.equals(manifest.format()))
            throw refused("Set format to " + FORMAT + ". This server reads no other format.");
        line(manifest.name(), MAX_NAME_LENGTH, "name");
        if (manifest.steps().isEmpty() || manifest.steps().size() > MAX_STEPS)
            throw refused("List 1 to " + MAX_STEPS + " steps.");
        var names = new HashSet<String>();
        for (var step : manifest.steps()) {
            key(step.name(), "step name");
            if (!names.add(step.name())) throw refused("List the step " + step.name() + " only once.");
            line(step.label(), MAX_LABEL_LENGTH, "label of the step " + step.name());
        }
        if (manifest.practices().isEmpty() || manifest.practices().size() > MAX_PRACTICES)
            throw refused("Name 1 to " + MAX_PRACTICES + " practices.");
        manifest.practices().forEach((key, practice) -> {
            key(key, "practice key");
            distinctKeys(practice.modelPurposes(), key);
            line(practice.reads().contract(), 32, "source contract of the practice " + key);
        });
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
    private static boolean storable(String text) {
        return text.chars().noneMatch(c -> Character.isISOControl(c) && c != '\n' && c != '\t')
                && StandardCharsets.UTF_8.newEncoder().canEncode(text);
    }

    /** For each file in path order: the byte length of the path, a colon and the path, then the same for the text. */
    private static String digest(SortedMap<String, String> files) {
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
