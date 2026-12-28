package de.tum.cit.aet.hephaestus.practices.version;

import de.tum.cit.aet.hephaestus.platform.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.practices.version.dto.DefinitionSlugs;
import de.tum.cit.aet.hephaestus.practices.version.dto.PracticeFileProblemDTO;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.OptionalLong;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.snakeyaml.engine.v2.api.LoadSettings;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.DatabindException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.exc.UnrecognizedPropertyException;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;
import tools.jackson.dataformat.yaml.YAMLFactory;
import tools.jackson.dataformat.yaml.YAMLMapper;
import tools.jackson.dataformat.yaml.YAMLParser;
import tools.jackson.dataformat.yaml.YAMLWriteFeature;

/**
 * A practice as a folder of files: {@code practice.md} holds YAML front matter and the criteria as its body, and
 * {@code guide.md}, {@code figures/<name>.svg} and {@code visual.svg} hold the rest. A workflow package lies in
 * {@code workflow/}. The export of a version from before workflows can hold a {@code script.ts}, which no save takes
 * back. The files are a serialization of {@link PracticeDefinition}, not a second model: reading checks a folder with
 * the validator of a save in the web app (ADR 0118 decision 1).
 */
@Component
public class PracticeFiles {
    public static final String FORMAT = "hephaestus.practice/1";
    public static final String PRACTICE = "practice.md";
    public static final String GUIDE = "guide.md";
    public static final String VISUAL = "visual.svg";
    public static final String SCRIPT = "script.ts";
    private static final String FIGURES = "figures/";
    /** The one limit for a whole practice: the bytes of its folder as {@link #write} gives it, with its package. */
    public static final int MAX_BYTES = 768 * 1024;

    static final String WORKFLOW = "workflow/";
    private static final Set<String> WORKFLOW_KEYS = Set.of("key", "practice");
    /** A move to another group saves no version, so the longest group and keys always count. YAML quotes digits. */
    private static final String LONGEST_KEY = "1".repeat(DefinitionSlugs.MAX_LENGTH);

    private static final Pattern FIGURE = PracticeGuidanceRules.FIGURE_SOURCE;
    private static final Set<String> KEYS = Set.of(
            "format",
            "name",
            "kind",
            "group",
            "reviewOn",
            "about",
            "appliesWhen",
            "reads",
            "reviewedBy",
            "lineNotes",
            "scan",
            "questions",
            "workflow",
            "guidance");
    private static final Map<String, String> FIELD_LABELS = Map.of(
            "name", "Name",
            "criteria", "Criteria",
            "appliesWhen", "Applies when",
            "reviewedBy", "Reviewed by",
            "questions", "the questions",
            "whyItMatters", "Why it matters",
            "whatGoodLooksLike", "What good looks like",
            "goingWell", "Going well",
            "visual", "the description of the visual");
    private static final Map<String, String> FILE_LABELS =
            Map.of(GUIDE, "the guide", VISUAL, "the visual", SCRIPT, "the script");
    private static final String UNKNOWN_FIELD = "Unknown field: ";
    private static final Set<String> REQUIRED_KEYS =
            Set.of("format", "name", "kind", "reviewOn", "about", "reads", "reviewedBy");
    private static final Set<String> GUIDANCE_KEYS =
            Set.of("whyItMatters", "whatGoodLooksLike", "goingWell", "visualAlt");

    private final JsonMapper json;
    private final PracticeDefinitionValidator validator;
    private final WorkflowFiles packages;
    private final YAMLMapper yaml;

    public PracticeFiles(JsonMapper json, PracticeDefinitionValidator validator) {
        this.json = json;
        this.validator = validator;
        this.packages = new WorkflowFiles(json);
        // The tree reader refuses a duplicate key, and the location pass refuses an alias.
        var settings = LoadSettings.builder()
                .setAllowDuplicateKeys(false)
                .setCodePointLimit(MAX_BYTES)
                .build();
        this.yaml = YAMLMapper.builder(YAMLFactory.builder()
                        .loadSettings(settings)
                        .disable(YAMLWriteFeature.WRITE_DOC_START_MARKER)
                        .enable(YAMLWriteFeature.MINIMIZE_QUOTES)
                        .enable(YAMLWriteFeature.LITERAL_BLOCK_STYLE)
                        // A text such as "1e3" or ".inf" must not read back as a number.
                        .enable(YAMLWriteFeature.ALWAYS_QUOTE_NUMBERS_AS_STRINGS)
                        .build())
                .build();
    }

    /** A folder that parsed and passed validation, or the problems that stop it. Exactly one is present. */
    public record Read(
            @Nullable CatalogPracticeDocument document,
            @Nullable FolderWorkflow workflow,
            List<PracticeFileProblemDTO> problems) {
        Read(List<PracticeFileProblemDTO> problems) {
            this(null, null, problems);
        }

        public Read {
            problems = List.copyOf(problems);
            if ((document == null) == problems.isEmpty())
                throw new IllegalArgumentException("A read has a document or problems, never both.");
        }
    }

    /** The files of one practice folder, by path relative to the folder. */
    public Map<String, String> write(CatalogPracticeDocument document) {
        return write(document, null);
    }

    /** As {@link #write(CatalogPracticeDocument)}, with the package that checks the practice. */
    public Map<String, String> write(CatalogPracticeDocument document, @Nullable FolderWorkflow workflow) {
        var definition = document.definition();
        ObjectNode tree = json.valueToTree(definition);
        var front = json.createObjectNode();
        front.put("format", FORMAT);
        front.put("name", definition.name());
        front.put("kind", document.kind().value());
        if (document.groupSlug() != null) front.put("group", document.groupSlug());
        ObjectNode reviewOn = (ObjectNode) tree.get("reviewOn");
        if (definition.reviewOn().state().isEmpty()) reviewOn.remove("state");
        front.set("reviewOn", reviewOn);
        front.set("about", tree.get("about"));
        if (definition.appliesWhen() != null) front.set("appliesWhen", tree.get("appliesWhen"));
        front.set("reads", tree.get("reads"));
        ObjectNode reviewedBy = (ObjectNode) tree.get("reviewedBy");
        if (definition.reviewedBy().humanReason() == null) reviewedBy.remove("humanReason");
        if (definition.reviewedBy().limits().isEmpty()) reviewedBy.remove("limits");
        front.set("reviewedBy", reviewedBy);
        if (definition.lineNotes()) front.put("lineNotes", true);
        if (definition.scan() != null) front.set("scan", tree.get("scan"));
        if (definition.questions() != null) front.set("questions", tree.get("questions"));
        if (workflow != null)
            front.putObject("workflow").put("key", workflow.key()).put("practice", workflow.practice());
        var guidance = definition.guidance();
        var guidanceNode = json.createObjectNode();
        if (guidance.whyItMatters() != null) guidanceNode.put("whyItMatters", guidance.whyItMatters());
        if (guidance.whatGoodLooksLike() != null) guidanceNode.put("whatGoodLooksLike", guidance.whatGoodLooksLike());
        if (guidance.goingWell() != null) guidanceNode.put("goingWell", guidance.goingWell());
        if (guidance.visual() != null)
            guidanceNode.put("visualAlt", guidance.visual().alt());
        if (!guidanceNode.isEmpty()) front.set("guidance", guidanceNode);

        var files = new TreeMap<String, String>();
        files.put(PRACTICE, "---\n" + yaml.writeValueAsString(front) + "---\n" + definition.criteria() + "\n");
        if (guidance.visual() != null) files.put(VISUAL, guidance.visual().svg());
        if (guidance.guide() != null) {
            files.put(GUIDE, guidance.guide().markdown());
            guidance.guide().figures().forEach((name, svg) -> files.put(FIGURES + name + ".svg", svg));
        }
        if (definition.script() != null) files.put(SCRIPT, definition.script());
        if (workflow != null) workflow.files().forEach((path, text) -> files.put(WORKFLOW + path, text));
        return files;
    }

    /**
     * Refuses a practice that could be saved but not exported and imported again. Every save of a text from outside
     * calls it. A use, an adoption or a reset of a saved practice does not, so a larger one from before stays usable.
     *
     * @param packaged the files of its workflow package; empty without one
     */
    public void requireSavable(CatalogPracticeDocument document, Map<String, String> packaged) {
        var refusal = refusal(document, packaged);
        if (refusal != null) throw refusal;
    }

    /** What {@link #requireSavable} throws, or null for a practice that can be saved. */
    @Nullable
    InvalidInputException refusal(CatalogPracticeDocument document, Map<String, String> packaged) {
        var folder = folder(document, packaged);
        long total = PracticeFolderSize.of(folder);
        if (total > MAX_BYTES) return PracticeFolderSize.tooLarge(folder, total);
        var problem = unstorable(document, folder);
        return problem == null ? null : new InvalidInputException(problem.message());
    }

    /** Refuses the files of a folder that are larger than a practice may be. */
    public static void requireSize(Map<String, String> files) {
        long total = PracticeFolderSize.of(files);
        if (total > MAX_BYTES) throw PracticeFolderSize.tooLarge(files, total);
    }

    private @Nullable PracticeFileProblemDTO unstorable(CatalogPracticeDocument document, Map<String, String> folder) {
        var definition = document.definition();
        // YAML writes such a character of the front matter as an escape, so the text of practice.md does not show it.
        var fields = json.<ObjectNode>valueToTree(definition);
        fields.remove("script");
        if (fields.remove("guidance") instanceof ObjectNode guidance) {
            guidance.remove("guide");
            if (guidance.get("visual") instanceof ObjectNode visual) visual.remove("svg");
            fields.setAll(guidance);
        }
        for (var field : fields.properties())
            if (!isStorable(strings(field.getValue())))
                return controlCharacters(PRACTICE, FIELD_LABELS.getOrDefault(field.getKey(), field.getKey()));
        for (var file : folder.entrySet())
            if (!file.getKey().equals(PRACTICE) && !isStorable(file.getValue()))
                return controlCharacters(file.getKey(), FILE_LABELS.getOrDefault(file.getKey(), file.getKey()));
        return null;
    }

    /** The bytes of the practice as files, if they are more than a save permits; empty otherwise. */
    public OptionalLong excess(CatalogPracticeDocument document, Map<String, String> packaged) {
        long total = PracticeFolderSize.of(folder(document, packaged));
        return total > MAX_BYTES ? OptionalLong.of(total) : OptionalLong.empty();
    }

    private Map<String, String> folder(CatalogPracticeDocument document, Map<String, String> packaged) {
        return write(
                new CatalogPracticeDocument(document.kind(), LONGEST_KEY, document.definition()),
                packaged.isEmpty() ? null : new FolderWorkflow(LONGEST_KEY, LONGEST_KEY, packaged));
    }

    private static boolean isStorable(String text) {
        return WorkflowFiles.storable(text.replace('\r', '\n'));
    }

    /** The practice editor shows fields and no files, so the message names the place as the editor does. */
    private static PracticeFileProblemDTO controlCharacters(String file, String place) {
        return problem(
                file,
                PracticeFileProblemDTO.FILE_INVALID,
                "Remove the control characters and the invalid Unicode characters from " + place + ".");
    }

    /** The separator keeps two halves of a character in two texts apart. */
    private static String strings(JsonNode node) {
        if (node.isString()) return node.asString();
        return node.valueStream().map(PracticeFiles::strings).collect(Collectors.joining("\n"));
    }

    private static PracticeFileProblemDTO sizeProblem(Map<String, String> folder, long total) {
        return problem(
                PRACTICE,
                PracticeFileProblemDTO.FOLDER_TOO_LARGE,
                Objects.toString(PracticeFolderSize.tooLarge(folder, total).getMessage(), ""));
    }

    /** Parses and validates one folder. {@code slug} is the folder's name. */
    public Read read(String slug, Map<String, String> files) {
        var problems = new ArrayList<PracticeFileProblemDTO>();
        if (slug.length() > DefinitionSlugs.MAX_LENGTH || !slug.matches(DefinitionSlugs.PRACTICE_PATTERN))
            problems.add(problem(
                    PRACTICE,
                    PracticeFileProblemDTO.SLUG_INVALID,
                    "Name the folder with a lowercase slug with single hyphens."));
        long total = 0;
        var normalized = new HashMap<String, String>();
        for (var file : files.entrySet()) {
            var path = file.getKey();
            var text = file.getValue().replace("\r\n", "\n");
            normalized.put(path, text);
            total += PracticeFolderSize.bytes(text);
            if (!isKnown(path))
                problems.add(problem(
                        path,
                        PracticeFileProblemDTO.UNKNOWN_FILE,
                        "A practice folder holds only " + PRACTICE + ", " + GUIDE + ", " + VISUAL
                                + ", figures/<name>.svg and the files of a workflow package in " + WORKFLOW + "."));
            else if (SCRIPT.equals(path))
                problems.add(
                        problem(path, PracticeFileProblemDTO.FILE_INVALID, PracticeDefinitionValidator.SCRIPT_REFUSED));
        }
        if (total > MAX_BYTES) problems.add(sizeProblem(normalized, total));
        var source = normalized.get(PRACTICE);
        if (source == null) {
            problems.add(problem(
                    PRACTICE, PracticeFileProblemDTO.PRACTICE_MISSING, "A practice folder needs " + PRACTICE + "."));
            return new Read(problems);
        }
        if (!problems.isEmpty()) return new Read(problems);
        return parse(source, normalized);
    }

    private Read parse(String source, Map<String, String> files) {
        if (!source.startsWith("---\n"))
            return refused(
                    PRACTICE,
                    1,
                    1,
                    PracticeFileProblemDTO.FRONT_MATTER_MISSING,
                    "Start " + PRACTICE + " with a line ---.");
        int end = source.indexOf("\n---\n", 3);
        if (end < 0)
            return refused(
                    PRACTICE,
                    null,
                    null,
                    PracticeFileProblemDTO.FRONT_MATTER_MISSING,
                    "Close the front matter with a line ---.");
        String header = source.substring(4, end + 1);
        String body = source.substring(end + 5);
        String criteria = body.endsWith("\n") ? body.substring(0, body.length() - 1) : body;
        JsonNode parsed;
        try {
            parsed = yaml.readTree(header);
        } catch (JacksonException exception) {
            var location = exception.getLocation();
            return refused(
                    PRACTICE,
                    location == null ? null : location.getLineNr() + 1,
                    location == null ? null : location.getColumnNr(),
                    PracticeFileProblemDTO.YAML_INVALID,
                    "The front matter is not valid YAML. Check the indentation, quotes and brackets near this line.");
        }
        var locations = new Locations(header);
        if (locations.alias() != null)
            return new Read(List.of(locations.at(
                    Objects.requireNonNull(locations.alias()),
                    PracticeFileProblemDTO.YAML_INVALID,
                    "Write the value out. A practice file uses no YAML alias.")));
        if (!(parsed instanceof ObjectNode front))
            return refused(
                    PRACTICE,
                    2,
                    1,
                    PracticeFileProblemDTO.FRONT_MATTER_INVALID,
                    "Write the front matter as YAML keys and values.");
        var problems = new ArrayList<PracticeFileProblemDTO>();
        for (var key : front.propertyNames())
            if (!KEYS.contains(key))
                problems.add(
                        locations.at("/" + key, PracticeFileProblemDTO.UNKNOWN_KEY, "Remove the key " + key + "."));
        for (var key : REQUIRED_KEYS)
            if (!front.has(key))
                problems.add(new PracticeFileProblemDTO(
                        PRACTICE, 2, 1, PracticeFileProblemDTO.KEY_MISSING, "Add the key " + key + "."));
        if (front.has("guidance") && !(front.get("guidance") instanceof ObjectNode))
            problems.add(locations.at(
                    "/guidance", PracticeFileProblemDTO.FIELD_INVALID, "Write guidance as keys and values."));
        if (front.path("guidance") instanceof ObjectNode guidance)
            for (var key : guidance.propertyNames())
                if (!GUIDANCE_KEYS.contains(key))
                    problems.add(locations.at(
                            "/guidance/" + key,
                            PracticeFileProblemDTO.UNKNOWN_KEY,
                            "Remove the key guidance." + key + "."));
        if (front.has("format") && !FORMAT.equals(text(front.path("format"))))
            problems.add(locations.at(
                    "/format",
                    PracticeFileProblemDTO.FORMAT_UNSUPPORTED,
                    "Set format to " + FORMAT + ". This server reads no other format."));
        var kindValue = text(front.path("kind"));
        ItemKind kind = null;
        try {
            if (kindValue != null) kind = new ItemKind(kindValue);
        } catch (IllegalArgumentException invalid) {
            kind = null;
        }
        if (front.has("kind") && kind == null)
            problems.add(locations.at(
                    "/kind",
                    PracticeFileProblemDTO.FIELD_INVALID,
                    "Set kind to the item kind that the practice reviews, such as scm.pull_request."));
        var group = text(front.path("group"));
        if (front.has("group") && (group == null || !group.matches(DefinitionSlugs.DEFINITION_PATTERN)))
            problems.add(locations.at(
                    "/group", PracticeFileProblemDTO.FIELD_INVALID, "Set group to the slug of a practice group."));
        var packaged = packaged(files);
        var workflowKey = text(front.path("workflow").path("key"));
        var workflowPractice = text(front.path("workflow").path("practice"));
        if (front.has("workflow")
                && (!(front.get("workflow") instanceof ObjectNode named)
                        || !Set.copyOf(named.propertyNames()).equals(WORKFLOW_KEYS)
                        || !WorkflowFiles.isKey(workflowKey)
                        || !WorkflowFiles.isKey(workflowPractice)))
            problems.add(locations.at(
                    "/workflow",
                    PracticeFileProblemDTO.FIELD_INVALID,
                    "Set workflow.key to the key of the package, and workflow.practice to the key of this practice in"
                            + " it. Use lowercase letters, digits and single hyphens."));
        if (front.has("workflow") == packaged.isEmpty())
            problems.add(
                    packaged.isEmpty()
                            ? locations.at(
                                    "/workflow",
                                    PracticeFileProblemDTO.WORKFLOW_MISSING,
                                    "Add the files of the package in " + WORKFLOW + ", or remove workflow.")
                            : problem(
                                    WORKFLOW + WorkflowFiles.MANIFEST,
                                    PracticeFileProblemDTO.WORKFLOW_MISSING,
                                    "Name the package in the front matter of " + PRACTICE + ", under workflow."));
        boolean hasVisual = files.containsKey(VISUAL);
        boolean hasAlt = front.path("guidance").has("visualAlt");
        if (hasVisual != hasAlt)
            problems.add(
                    hasVisual
                            ? problem(
                                    VISUAL,
                                    PracticeFileProblemDTO.VISUAL_ALT_MISSING,
                                    "Describe " + VISUAL + " in guidance.visualAlt.")
                            : locations.at(
                                    "/guidance/visualAlt",
                                    PracticeFileProblemDTO.VISUAL_MISSING,
                                    "Add " + VISUAL + " or remove visualAlt."));
        if (!problems.isEmpty()) return new Read(problems);

        var definition = definitionNode(front, criteria, files);
        PracticeDefinition authored;
        try {
            authored = json.readerFor(PracticeDefinition.class)
                    .with(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                    .with(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
                    .readValue(definition);
        } catch (DatabindException exception) {
            var pointer = pointer(exception.getPath());
            var name = pointer.isEmpty()
                    ? "the front matter"
                    : pointer.substring(1).replace('/', '.');
            var cause = exception.getCause();
            if (exception instanceof UnrecognizedPropertyException unknown)
                return new Read(List.of(locations.at(
                        pointer,
                        PracticeFileProblemDTO.UNKNOWN_KEY,
                        "Remove the key " + unknown.getPropertyName() + ".")));
            // ClosedPracticeInput refuses an unknown nested key from its any-setter, with the key in its message.
            var reason = cause instanceof IllegalArgumentException invalid ? invalid.getMessage() : null;
            if (reason != null && reason.startsWith(UNKNOWN_FIELD))
                return new Read(List.of(locations.at(
                        pointer,
                        PracticeFileProblemDTO.UNKNOWN_KEY,
                        "Remove the key " + reason.substring(UNKNOWN_FIELD.length()) + ".")));
            var message = reason != null
                    ? reason
                    : "Check the value of " + name + ". It does not have the form that the practice editor saves.";
            return new Read(List.of(locations.at(pointer, PracticeFileProblemDTO.FIELD_INVALID, message)));
        }
        var guidanceProblem = guidanceProblem(authored.guidance());
        if (guidanceProblem != null) return new Read(List.of(guidanceProblem));
        try {
            // A folder written before the current contract reads while its sources are unchanged.
            validator.validateBundled(Objects.requireNonNull(kind), authored);
        } catch (IllegalArgumentException invalid) {
            return refused(
                    PRACTICE,
                    null,
                    null,
                    PracticeFileProblemDTO.DEFINITION_INVALID,
                    Objects.toString(invalid.getMessage(), ""));
        }
        var unused = files.keySet().stream()
                .filter(path -> FIGURE.matcher(path).matches())
                .filter(path -> authored.guidance().guide() == null
                        || !authored.guidance().guide().figures().containsKey(figureName(path)))
                .map(path -> problem(
                        path, PracticeFileProblemDTO.FIGURE_UNUSED, "Show this figure in " + GUIDE + ", or remove it."))
                .toList();
        if (!unused.isEmpty()) return new Read(unused);
        var document = new CatalogPracticeDocument(Objects.requireNonNull(kind), group, authored);
        FolderWorkflow workflow = null;
        if (workflowKey != null && workflowPractice != null) {
            try {
                workflow = new FolderWorkflow(
                        workflowKey, workflowPractice, packages.check(packaged).files());
            } catch (InvalidInputException invalid) {
                return new Read(List.of(workflowProblem(Objects.toString(invalid.getMessage(), ""))));
            }
        }
        // The files can be shorter than the ones that an export writes for the same practice.
        var exported = folder(document, workflow == null ? Map.of() : workflow.files());
        long size = PracticeFolderSize.of(exported);
        if (size > MAX_BYTES) return new Read(List.of(sizeProblem(exported, size)));
        var unstorable = unstorable(document, exported);
        if (unstorable != null) return new Read(List.of(unstorable));
        return new Read(document, workflow, List.of());
    }

    private static Map<String, String> packaged(Map<String, String> files) {
        return files.entrySet().stream()
                .filter(file -> file.getKey().startsWith(WORKFLOW))
                .collect(Collectors.toMap(file -> file.getKey().substring(WORKFLOW.length()), Map.Entry::getValue));
    }

    /** A visual or a guide that the validator would refuse, placed on its own file. */
    private static @Nullable PracticeFileProblemDTO guidanceProblem(PracticeGuidance guidance) {
        try {
            if (guidance.visual() != null) PracticeGuidanceRules.validate(guidance.visual());
        } catch (IllegalArgumentException invalid) {
            return problem(VISUAL, PracticeFileProblemDTO.FILE_INVALID, Objects.toString(invalid.getMessage(), ""));
        }
        if (guidance.guide() != null)
            for (var figure : guidance.guide().figures().entrySet()) {
                try {
                    PracticeGuidanceRules.validateSvg("The figure “" + figure.getKey() + "”", figure.getValue());
                } catch (IllegalArgumentException invalid) {
                    return problem(
                            FIGURES + figure.getKey() + ".svg",
                            PracticeFileProblemDTO.FILE_INVALID,
                            Objects.toString(invalid.getMessage(), ""));
                }
            }
        try {
            if (guidance.guide() != null) PracticeGuidanceRules.validate(guidance.guide());
        } catch (IllegalArgumentException invalid) {
            return problem(GUIDE, PracticeFileProblemDTO.FILE_INVALID, Objects.toString(invalid.getMessage(), ""));
        }
        return null;
    }

    private ObjectNode definitionNode(ObjectNode front, String criteria, Map<String, String> files) {
        var definition = json.createObjectNode();
        definition.set("name", front.get("name"));
        var reviewOn = front.get("reviewOn");
        if (reviewOn instanceof ObjectNode on && !on.has("state")) on.putObject("state");
        definition.set("reviewOn", reviewOn);
        definition.set(
                "appliesWhen",
                front.has("appliesWhen") ? front.get("appliesWhen") : JsonNodeFactory.instance.nullNode());
        definition.set("about", front.get("about"));
        definition.set("reads", front.get("reads"));
        var reviewedBy = front.get("reviewedBy");
        if (reviewedBy instanceof ObjectNode by) {
            if (!by.has("humanReason")) by.putNull("humanReason");
            if (!by.has("limits")) by.putArray("limits");
        }
        definition.set("reviewedBy", reviewedBy);
        definition.put("criteria", criteria);
        definition.putNull("script");
        definition.set("scan", front.has("scan") ? front.get("scan") : JsonNodeFactory.instance.nullNode());
        definition.set(
                "lineNotes",
                front.has("lineNotes") ? front.get("lineNotes") : JsonNodeFactory.instance.booleanNode(false));
        if (front.has("questions")) definition.set("questions", front.get("questions"));
        var authored = front.path("guidance");
        var guidance = definition.putObject("guidance");
        for (var key : List.of("whyItMatters", "whatGoodLooksLike", "goingWell"))
            guidance.set(key, authored.has(key) ? authored.get(key) : JsonNodeFactory.instance.nullNode());
        var visual = files.get(VISUAL);
        if (visual == null) guidance.putNull("visual");
        else guidance.putObject("visual").put("svg", visual).set("alt", authored.get("visualAlt"));
        var guide = files.get(GUIDE);
        if (guide == null) guidance.putNull("guide");
        else {
            var node = guidance.putObject("guide");
            node.put("markdown", guide);
            var figures = node.putObject("figures");
            for (var name : PracticeGuidanceRules.figureNames(guide)) {
                var svg = files.get(FIGURES + name + ".svg");
                if (svg != null) figures.put(name, svg);
            }
        }
        return definition;
    }

    private static @Nullable String text(JsonNode node) {
        return node.isString() ? node.asString() : null;
    }

    private static boolean isKnown(String path) {
        return PRACTICE.equals(path)
                || GUIDE.equals(path)
                || VISUAL.equals(path)
                || SCRIPT.equals(path)
                || path.startsWith(WORKFLOW)
                || FIGURE.matcher(path).matches();
    }

    private static String figureName(String path) {
        var matcher = FIGURE.matcher(path);
        if (!matcher.matches()) throw new IllegalArgumentException("Not a figure path: " + path);
        return matcher.group(1);
    }

    private static String pointer(List<JacksonException.Reference> path) {
        var pointer = new StringBuilder();
        for (var reference : path) {
            pointer.append('/');
            pointer.append(reference.getPropertyName() != null ? reference.getPropertyName() : reference.getIndex());
        }
        return pointer.toString();
    }

    /** A problem of the package in the folder, placed on its manifest. */
    public static PracticeFileProblemDTO workflowProblem(String message) {
        return problem(WORKFLOW + WorkflowFiles.MANIFEST, PracticeFileProblemDTO.FILE_INVALID, message);
    }

    private static PracticeFileProblemDTO problem(String file, String code, String message) {
        return new PracticeFileProblemDTO(file, null, null, code, message);
    }

    private static Read refused(
            String file, @Nullable Integer line, @Nullable Integer column, String code, String message) {
        return new Read(List.of(new PracticeFileProblemDTO(file, line, column, code, message)));
    }

    /** Where each JSON pointer of the front matter starts in {@code practice.md}, to place a problem on its line. */
    private final class Locations {
        private final Map<String, int[]> starts = new LinkedHashMap<>();
        private @Nullable String alias;

        Locations(String header) {
            // Built only for a header that readTree parsed, so the token stream reads to its end.
            try (var parser = yaml.createParser(header)) {
                while (parser.nextToken() != null) {
                    if (parser.currentToken() == JsonToken.END_OBJECT || parser.currentToken() == JsonToken.END_ARRAY)
                        continue;
                    var location = parser.currentTokenLocation();
                    if (alias == null && parser instanceof YAMLParser yamlParser && yamlParser.isCurrentAlias())
                        alias = parser.streamReadContext().pathAsPointer().toString();
                    // Line 1 of practice.md is the opening ---, so the header's first line is line 2.
                    starts.putIfAbsent(
                            parser.streamReadContext().pathAsPointer().toString(),
                            new int[] {location.getLineNr() + 1, location.getColumnNr()});
                }
            }
        }

        @Nullable
        String alias() {
            return alias;
        }

        PracticeFileProblemDTO at(String pointer, String code, String message) {
            for (var candidate = pointer; ; candidate = candidate.substring(0, candidate.lastIndexOf('/'))) {
                var start = starts.get(candidate);
                if (start != null) return new PracticeFileProblemDTO(PRACTICE, start[0], start[1], code, message);
                if (candidate.isEmpty()) return new PracticeFileProblemDTO(PRACTICE, null, null, code, message);
            }
        }
    }
}
