package de.tum.cit.aet.hephaestus.learning.catalog.mcp;

import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpTool;
import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpToolFor;
import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpTools;
import de.tum.cit.aet.hephaestus.accounts.sessions.grants.McpScope;
import de.tum.cit.aet.hephaestus.learning.competencies.CompetencyController;
import de.tum.cit.aet.hephaestus.learning.competencies.CompetencyService;
import de.tum.cit.aet.hephaestus.learning.competencies.dto.UpdateCompetencyLookRequestDTO;
import de.tum.cit.aet.hephaestus.learning.material.LearningController;
import de.tum.cit.aet.hephaestus.learning.material.LearningEntryController;
import de.tum.cit.aet.hephaestus.learning.material.LearningEntryService;
import de.tum.cit.aet.hephaestus.learning.material.LearningReads;
import de.tum.cit.aet.hephaestus.learning.material.StaleDraftException;
import de.tum.cit.aet.hephaestus.learning.material.contract.LearningKind;
import de.tum.cit.aet.hephaestus.learning.material.contract.LearningRefDTO;
import de.tum.cit.aet.hephaestus.learning.material.contract.LearningState;
import de.tum.cit.aet.hephaestus.learning.material.dto.ChangeKeysRequestDTO;
import de.tum.cit.aet.hephaestus.learning.material.dto.CreateLearningEntryRequestDTO;
import de.tum.cit.aet.hephaestus.learning.material.dto.LearningPictureDTO;
import de.tum.cit.aet.hephaestus.learning.material.dto.LearningVersionDTO;
import de.tum.cit.aet.hephaestus.learning.material.dto.ManagedLearningEntryDTO;
import de.tum.cit.aet.hephaestus.learning.material.dto.SaveLearningDraftRequestDTO;
import de.tum.cit.aet.hephaestus.learning.material.dto.SetLearningStateRequestDTO;
import de.tum.cit.aet.hephaestus.organizations.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContextHolder;
import de.tum.cit.aet.hephaestus.platform.audit.AuditExempt;
import de.tum.cit.aet.hephaestus.platform.audit.AuditLedger;
import de.tum.cit.aet.hephaestus.platform.audit.Audited;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.web.errors.InvalidInputException;
import io.modelcontextprotocol.spec.McpSchema;
import jakarta.validation.Validator;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * The tools with which a client of a workspace admin writes competencies and practices. Each one stands for one HTTP
 * handler. No answer names a person.
 */
@Component
@ConditionalOnServerRole
@ConditionalOnBooleanProperty("hephaestus.mcp.enabled")
@RequiredArgsConstructor
class LearningTools {
    static final int PAGE_SIZE = 20;

    private static final String KEY = "\"key\": {\"type\": \"string\", \"pattern\": \"^[a-z0-9]+(-[a-z0-9]+)*$\","
            + " \"minLength\": 3, \"maxLength\": 64, \"description\": \"The key of the competency or practice\"}";
    private static final String CURSOR =
            "\"cursor\": {\"type\": \"string\", \"description\": \"nextCursor of the preceding part\"}";
    private static final String PICTURE =
            "\"picture\": {\"type\": \"string\", \"description\": \"The file name of a picture, to get its SVG\"}";
    private static final String PAGE =
            "\"page\": {\"type\": \"integer\", \"minimum\": 0, \"description\": \"Zero-based page of 20\"}";
    private static final String REVISION = "\"expectedRevision\": {\"type\": \"integer\", \"minimum\": 1,"
            + " \"description\": \"The revision that get_learning_draft returned\"}";
    private static final String CURRENT = "\"currentVersion\": {\"type\": \"integer\", \"minimum\": 1,"
            + " \"description\": \"The version in use, from list_learning_entries\"}";
    private static final String TEXTS = """
            "name": {"type": "string", "minLength": 1, "maxLength": 128},
            "summary": {"type": "string", "maxLength": 300, "description": "One or two sentences that people read in the list"},
            "page": {"type": ["string", "null"], "maxLength": 12000, "description": "Markdown. Required to publish a practice"}
            """;
    private static final String KEY_LIST =
            "{\"type\": \"array\", \"maxItems\": 1000, \"items\": {\"type\": \"string\"}}";

    static final String KEY_CURSOR_INPUT = input("\"key\"", KEY, CURSOR);
    static final String PAGE_INPUT = input("", PAGE);
    private static final String LIST_INPUT =
            input("", PAGE, "\"kind\": {\"enum\": " + names(LearningKind.values()) + "}");
    private static final String KEY_PAGE_INPUT = input("\"key\"", KEY, PAGE);
    static final String WORDS_INPUT = input("\"key\"", KEY, CURSOR, PICTURE);
    private static final String REVISION_INPUT = input("\"key\", \"expectedRevision\"", KEY, REVISION);
    private static final String VERSION_INPUT = input(
            "\"key\", \"number\", \"currentVersion\"",
            KEY,
            "\"number\": {\"type\": \"integer\", \"minimum\": 1}",
            CURRENT);
    private static final String VERSION_WORDS_INPUT =
            input("\"key\", \"number\"", KEY, "\"number\": {\"type\": \"integer\", \"minimum\": 1}", CURSOR, PICTURE);
    private static final String DELETE_INPUT = input(
            "\"key\", \"currentVersion\", \"draftRevision\"",
            KEY,
            nullable(CURRENT),
            "\"draftRevision\": {\"type\": [\"integer\", \"null\"], \"minimum\": 1,"
                    + " \"description\": \"The draft that waits, from list_learning_entries\"}");
    private static final String STATE_INPUT = input(
            "\"key\", \"state\"",
            KEY,
            "\"state\": {\"enum\": [\"ACTIVE\", \"ARCHIVED\"],"
                    + " \"description\": \"ARCHIVED hides the entry from the lists, ACTIVE brings it back\"}");
    private static final String KEYS = "\"from\": " + KEY_LIST + ", \"to\": " + KEY_LIST;
    private static final String KEYS_INPUT = input("\"key\", \"from\", \"to\"", KEY, KEYS);
    private static final String ORDER_INPUT = input("\"from\", \"to\"", KEYS);
    private static final String LOOK = """
            "icon": {"type": ["string", "null"], "maxLength": 64, "description": "Only for a competency"},
            "color": {"type": ["string", "null"], "maxLength": 32, "description": "Only for a competency"}
            """;
    private static final String LOOK_INPUT = input("\"key\", \"icon\", \"color\"", KEY, LOOK);
    private static final String CREATE_INPUT = input(
            "\"key\", \"kind\", \"name\"",
            KEY,
            "\"kind\": {\"enum\": " + names(LearningKind.values()) + "}",
            TEXTS,
            LOOK,
            "\"competencies\": {\"type\": \"array\", \"maxItems\": 200, \"items\": {\"type\": \"string\"},"
                    + " \"description\": \"The keys of the competencies that a new practice explains\"}",
            pictures("\"string\""));
    private static final String SAVE_INPUT = input(
            "\"key\", \"expectedRevision\", \"currentVersion\", \"name\", \"summary\", \"page\", \"pictures\"",
            KEY,
            nullable(REVISION),
            nullable(CURRENT),
            TEXTS,
            pictures("[\"string\", \"null\"]"));

    static final String ENTRY = """
            {"type": "object", "additionalProperties": false,
             "required": ["key", "kind", "name", "state", "origin", "releaseOffered", "currentVersion", "draftRevision", "material", "competencies"],
             "properties": {
               "key": {"type": "string"}, "kind": {"enum": %s}, "name": {"type": "string"}, "state": {"enum": %s},
               "origin": {"enum": %s, "description": "OWN: written here. CHANGED_HERE: from the catalog, with other words now"},
               "releaseOffered": {"type": "boolean"},
               "currentVersion": {"type": ["integer", "null"]}, "draftRevision": {"type": ["integer", "null"]},
               "material": {"type": "array", "items": {"type": "string"}},
               "competencies": {"type": "array", "items": {"type": "string"}}}}
            """.formatted(
                    names(LearningKind.values()),
                    names(LearningState.values()),
                    names(ManagedLearningEntryDTO.Origin.values()));
    static final String WORDS = """
            {"type": "object", "description": "The fields that the tool names. A large answer returns json and nextCursor instead."}
            """;
    private static final String VERSION = """
            {"type": "object", "additionalProperties": false,
             "required": ["number", "name", "publishedAt", "current", "fromCatalog"],
             "properties": {"number": {"type": "integer"}, "name": {"type": "string"}, "publishedAt": {"type": "string"},
                            "current": {"type": "boolean"}, "fromCatalog": {"type": "boolean"}}}
            """;
    private static final String DELETED = """
            {"type": "object", "additionalProperties": false, "required": ["key", "deleted"],
             "properties": {"key": {"type": "string"}, "deleted": {"type": "boolean"}}}
            """;
    private static final String ORDER = """
            {"type": "object", "additionalProperties": false, "required": ["competencies"],
             "properties": {"competencies": {"type": "array", "items": {"type": "string"}}}}
            """;

    private final LearningEntryService entries;
    private final LearningReads reads;
    private final CompetencyService competencies;
    private final Validator validator;
    private final JsonMapper json;

    static WorkspaceContext ctx() {
        return WorkspaceContextHolder.getContext();
    }

    static String key(Map<String, Object> arguments) {
        return McpTools.requiredString(arguments, "key");
    }

    private static int revision(Map<String, Object> arguments) {
        return McpTools.optionalInt(arguments, "expectedRevision", 0);
    }

    private static @Nullable Integer number(Map<String, Object> arguments, String name) {
        return arguments.get(name) == null ? null : McpTools.optionalInt(arguments, name, 0);
    }

    private static String names(Enum<?>[] values) {
        return Arrays.stream(values)
                .map(value -> "\"" + value.name() + "\"")
                .collect(Collectors.joining(", ", "[", "]"));
    }

    private static String nullable(String property) {
        return property.replace("\"integer\"", "[\"integer\", \"null\"]");
    }

    private static String input(String required, String... properties) {
        return "{\"type\": \"object\", \"additionalProperties\": false, \"required\": [" + required
                + "], \"properties\": {" + String.join(", ", properties) + "}}";
    }

    private static String pictures(String svg) {
        return """
            "pictures": {"type": "array", "maxItems": 4, "items": {
              "type": "object", "additionalProperties": false, "required": ["fileName", "svg"],
              "properties": {"fileName": {"type": "string", "pattern": "^[a-z0-9-]+\\\\.svg$"}, "svg": {"type": %s, "maxLength": 65536}}}}
            """.formatted(svg);
    }

    /** The output schema of a list with these rows. */
    static String page(String name, String row) {
        return "{\"type\": \"object\", \"additionalProperties\": false, \"required\": [\"" + name
                + "\", \"page\", \"hasMore\"], \"properties\": {\"page\": {\"type\": \"integer\"},"
                + " \"hasMore\": {\"type\": \"boolean\"}, \"" + name + "\": {\"type\": \"array\", \"items\": " + row
                + "}}}";
    }

    /** One page of a list. A page past the end is empty and has no more. */
    static McpSchema.CallToolResult page(String name, List<?> rows, Map<String, Object> arguments) {
        int page = McpTools.optionalInt(arguments, "page", 0);
        int from = (int) Math.min((long) page * PAGE_SIZE, rows.size());
        int to = Math.min(from + PAGE_SIZE, rows.size());
        return McpTools.result(Map.of(name, rows.subList(from, to), "page", page, "hasMore", to < rows.size()));
    }

    McpSchema.Tool read(String name, String title, String description, String input, String output) {
        var paging = output.equals(WORDS) ? McpTools.DETAIL_PAGING : "";
        return McpTools.readTool(json, name, title, description + paging + McpTools.OUTSIDE_TEXT, input, output);
    }

    McpSchema.Tool change(
            String name, String title, String description, String input, String output, McpTools.Effect effect) {
        return McpTools.writeTool(
                json, new McpTools.Text(name, title, description + McpTools.OUTSIDE_TEXT), input, output, effect);
    }

    <T> T input(Map<String, Object> body, Class<T> type) {
        return McpTools.input(McpTools.withNulls(json), validator, body, type);
    }

    private ChangeKeysRequestDTO keys(Map<String, Object> arguments) {
        return input(
                Map.of(
                        "from",
                        arguments.getOrDefault("from", List.of()),
                        "to",
                        arguments.getOrDefault("to", List.of())),
                ChangeKeysRequestDTO.class);
    }

    /** Runs one change of an entry and answers how the entry is listed then. */
    McpSchema.CallToolResult changed(Map<String, Object> arguments, Consumer<String> change) {
        try {
            change.accept(key(arguments));
        } catch (StaleDraftException stale) {
            throw StaleDraftException.withoutPerson(stale);
        }
        return entry(arguments);
    }

    private McpSchema.CallToolResult entry(Map<String, Object> arguments) {
        var key = key(arguments);
        return McpTools.result(reads.managed(ctx()).stream()
                .filter(entry -> entry.key().equals(key))
                .findFirst()
                .map(Entry::of)
                .orElseThrow(() -> new EntityNotFoundException("Competency or practice", key)));
    }

    private static Map<String, Object> content(Map<String, Object> arguments, Object pictures) {
        var content = new HashMap<String, Object>();
        content.put("name", arguments.get("name"));
        content.put("summary", arguments.getOrDefault("summary", ""));
        content.put("page", arguments.get("page"));
        content.put("pictures", pictures);
        return content;
    }

    /** The pictures of a save. One without its SVG is the stored one of this name, from the draft or from the words in use. */
    private List<Map<String, Object>> pictures(Map<String, Object> arguments, boolean hasDraft) {
        var sent = json.convertValue(arguments.get("pictures"), new TypeReference<List<Map<String, Object>>>() {});
        if (sent.stream().allMatch(picture -> picture.get("svg") != null)) return sent;
        var stored = (hasDraft
                        ? entries.draft(ctx(), key(arguments)).pictures()
                        : reads.entry(ctx(), key(arguments)).pictures())
                .stream().collect(Collectors.toMap(LearningPictureDTO::fileName, LearningPictureDTO::svg));
        return sent.stream()
                .map(picture -> {
                    if (picture.get("svg") != null) return picture;
                    var name = String.valueOf(picture.get("fileName"));
                    var svg = stored.get(name);
                    if (svg == null)
                        throw new InvalidInputException(
                                "There is no stored picture with the name " + name + ". Send its SVG.");
                    return Map.<String, Object>of("fileName", name, "svg", svg);
                })
                .toList();
    }

    /** The words of an entry with the names of its pictures, or the one picture that the call names. */
    McpSchema.CallToolResult words(Map<String, Object> arguments, Object words, List<LearningPictureDTO> pictures) {
        var wanted = McpTools.optionalString(arguments, "picture").orElse(null);
        if (wanted == null) {
            var names = pictures.stream().map(LearningPictureDTO::fileName).toList();
            return detail(words(words, names), arguments);
        }
        return pictures.stream()
                .filter(picture -> picture.fileName().equals(wanted))
                .findFirst()
                .map(picture -> detail(McpTools.fields(json, picture), arguments))
                .orElseThrow(() -> new EntityNotFoundException("Picture", wanted));
    }

    Map<String, Object> words(Object words, List<String> pictures) {
        var fields = McpTools.fields(json, words);
        fields.remove("updatedBy");
        fields.put("pictures", pictures);
        return fields;
    }

    McpSchema.CallToolResult detail(Map<String, Object> fields, Map<String, Object> arguments) {
        return McpTools.detail(json, fields, arguments);
    }

    record Entry(
            String key,
            String kind,
            String name,
            String state,
            String origin,
            boolean releaseOffered,
            @Nullable Integer currentVersion,
            @Nullable Integer draftRevision,
            List<String> material,
            List<String> competencies) {
        static Entry of(ManagedLearningEntryDTO entry) {
            var draft = entry.draft();
            return new Entry(
                    entry.key(),
                    entry.kind().name(),
                    entry.name(),
                    entry.state().name(),
                    entry.origin().name(),
                    entry.releaseOffered(),
                    entry.currentVersion(),
                    draft == null ? null : draft.revision(),
                    entry.material().stream().map(LearningRefDTO::key).toList(),
                    entry.competencies().stream().map(LearningRefDTO::key).toList());
        }
    }

    private record PublishedVersion(int number, String name, String publishedAt, boolean current, boolean fromCatalog) {
        static PublishedVersion of(LearningVersionDTO version) {
            return new PublishedVersion(
                    version.number(),
                    version.name(),
                    version.publishedAt().toString(),
                    version.current(),
                    version.fromCatalog());
        }
    }

    @Component
    @ConditionalOnServerRole
    @ConditionalOnBooleanProperty("hephaestus.mcp.enabled")
    @McpToolFor(controller = LearningEntryController.class, method = "list", scope = McpScope.PRACTICES_READ)
    @RequiredArgsConstructor
    static class ListEntries implements McpTool {
        private final LearningTools tools;

        @Override
        public McpSchema.Tool definition() {
            return tools.read(
                    "list_learning_entries",
                    "List competencies and practices",
                    "Lists the competencies of this workspace in their order, then its practices by name, "
                            + "in every state, 20 to a page. A competency names what explains it, and a practice "
                            + "names its competencies. currentVersion is the version that people read, and draftRevision the "
                            + "draft that waits. Each one is null if there is none. releaseOffered "
                            + "says that list_learning_releases has a newer text. get_learning_entry returns the text "
                            + "that people read, and get_learning_draft the text of a draft.",
                    LIST_INPUT,
                    page("entries", ENTRY));
        }

        @Override
        @RequireAtLeastWorkspaceAdmin
        public McpSchema.CallToolResult call(Map<String, Object> arguments) {
            var kind = McpTools.optionalString(arguments, "kind").orElse(null);
            return page(
                    "entries",
                    tools.reads.managed(ctx()).stream()
                            .filter(entry -> kind == null || entry.kind().name().equals(kind))
                            .map(Entry::of)
                            .toList(),
                    arguments);
        }
    }

    @Component
    @ConditionalOnServerRole
    @ConditionalOnBooleanProperty("hephaestus.mcp.enabled")
    @McpToolFor(controller = LearningController.class, method = "entry", scope = McpScope.PRACTICES_READ)
    @RequiredArgsConstructor
    static class GetEntry implements McpTool {
        private final LearningTools tools;

        @Override
        public McpSchema.Tool definition() {
            return tools.read(
                    "get_learning_entry",
                    "Get a competency or practice",
                    "Returns the words of a competency or practice that people read: name, summary, page in "
                            + "Markdown, the names of its pictures, and the entries that belong to it. Pass picture "
                            + "to get the SVG of one picture. An entry that nobody published has no words yet: use "
                            + "get_learning_draft.",
                    WORDS_INPUT,
                    WORDS);
        }

        @Override
        @RequireAtLeastWorkspaceAdmin
        public McpSchema.CallToolResult call(Map<String, Object> arguments) {
            var entry = tools.reads.entry(ctx(), key(arguments));
            return tools.words(arguments, entry, entry.pictures());
        }
    }

    @Component
    @ConditionalOnServerRole
    @ConditionalOnBooleanProperty("hephaestus.mcp.enabled")
    @McpToolFor(controller = LearningEntryController.class, method = "draft", scope = McpScope.PRACTICES_READ)
    @RequiredArgsConstructor
    static class GetDraft implements McpTool {
        private final LearningTools tools;

        @Override
        public McpSchema.Tool definition() {
            return tools.read(
                    "get_learning_draft",
                    "Get a learning draft",
                    "Returns the draft of a competency or practice: its words, the names of its pictures, "
                            + "and the revision that save_learning_draft and publish_learning_draft must name. Pass "
                            + "picture to get the SVG of one picture.",
                    WORDS_INPUT,
                    WORDS);
        }

        @Override
        @RequireAtLeastWorkspaceAdmin
        public McpSchema.CallToolResult call(Map<String, Object> arguments) {
            var draft = tools.entries.draft(ctx(), key(arguments));
            return tools.words(arguments, draft, draft.pictures());
        }
    }

    @Component
    @ConditionalOnServerRole
    @ConditionalOnBooleanProperty("hephaestus.mcp.enabled")
    @McpToolFor(controller = LearningEntryController.class, method = "create", scope = McpScope.PRACTICES_WRITE)
    @RequiredArgsConstructor
    static class CreateEntry implements McpTool {
        private final LearningTools tools;

        @Override
        public McpSchema.Tool definition() {
            return tools.change(
                    "create_learning_entry",
                    "Create a competency or practice",
                    "Starts a competency or a practice as a draft that only admins see. The key is its name "
                            + "in addresses and never changes. A practice can name the competencies that it explains. "
                            + "Only a competency has an icon and a color. Finish the draft with save_learning_draft, "
                            + "then use publish_learning_draft. Undo it with delete_learning_entry.",
                    CREATE_INPUT,
                    ENTRY,
                    McpTools.Effect.ADDS);
        }

        @Override
        @RequireAtLeastWorkspaceAdmin
        @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "LEARNING_ENTRY")
        public McpSchema.CallToolResult call(Map<String, Object> arguments) {
            var body = new HashMap<String, Object>();
            for (var name : List.of("key", "kind", "icon", "color")) body.put(name, arguments.get(name));
            body.put("competencies", arguments.getOrDefault("competencies", List.of()));
            body.put("content", content(arguments, arguments.getOrDefault("pictures", List.of())));
            tools.entries.create(ctx(), tools.input(body, CreateLearningEntryRequestDTO.class));
            return tools.entry(arguments);
        }
    }

    @Component
    @ConditionalOnServerRole
    @ConditionalOnBooleanProperty("hephaestus.mcp.enabled")
    @McpToolFor(controller = LearningEntryController.class, method = "saveDraft", scope = McpScope.PRACTICES_WRITE)
    @RequiredArgsConstructor
    static class SaveDraft implements McpTool {
        private final LearningTools tools;

        @Override
        public McpSchema.Tool definition() {
            return tools.change(
                    "save_learning_draft",
                    "Save a learning draft",
                    "Replaces the whole draft of a competency or practice, or starts one. People do not "
                            + "read it before publish_learning_draft. Name the revision from get_learning_draft as "
                            + "expectedRevision. To start a draft, send null and name the version that you started "
                            + "from as currentVersion. If somebody else changed the entry since, nothing is saved. Write the page in Markdown without HTML. "
                            + "Show each picture with ![description](file-name.svg), and send every picture that the "
                            + "page shows: svg null keeps the stored picture of that name. discard_learning_draft "
                            + "throws the draft of a published entry away.",
                    SAVE_INPUT,
                    ENTRY,
                    McpTools.Effect.CHANGES);
        }

        @Override
        @RequireAtLeastWorkspaceAdmin
        @AuditExempt(reason = "The draft says who saved it, and people read its words only after a publication")
        public McpSchema.CallToolResult call(Map<String, Object> arguments) {
            var revision = arguments.get("expectedRevision");
            var body = new HashMap<String, Object>();
            body.put("expectedRevision", revision);
            body.put("currentVersion", arguments.get("currentVersion"));
            body.put("content", content(arguments, tools.pictures(arguments, revision != null)));
            var request = tools.input(body, SaveLearningDraftRequestDTO.class);
            return tools.changed(
                    arguments,
                    key -> tools.entries.saveDraft(
                            ctx(), key, request.expectedRevision(), request.currentVersion(), request.content()));
        }
    }

    @Component
    @ConditionalOnServerRole
    @ConditionalOnBooleanProperty("hephaestus.mcp.enabled")
    @McpToolFor(controller = LearningEntryController.class, method = "discardDraft", scope = McpScope.PRACTICES_WRITE)
    @RequiredArgsConstructor
    static class DiscardDraft implements McpTool {
        private final LearningTools tools;

        @Override
        public McpSchema.Tool definition() {
            return tools.change(
                    "discard_learning_draft",
                    "Discard a learning draft",
                    "Throws the draft of a published competency or practice away. The words that people "
                            + "read stay, and nothing brings the draft back. An entry that nobody published has only "
                            + "its draft: use delete_learning_entry.",
                    REVISION_INPUT,
                    ENTRY,
                    McpTools.Effect.REMOVES);
        }

        @Override
        @RequireAtLeastWorkspaceAdmin
        @AuditExempt(reason = "People never read a draft, and the words in use stay")
        public McpSchema.CallToolResult call(Map<String, Object> arguments) {
            return tools.changed(arguments, key -> tools.entries.discardDraft(ctx(), key, revision(arguments)));
        }
    }

    @Component
    @ConditionalOnServerRole
    @ConditionalOnBooleanProperty("hephaestus.mcp.enabled")
    @McpToolFor(controller = LearningEntryController.class, method = "publish", scope = McpScope.PRACTICES_PUBLISH)
    @RequiredArgsConstructor
    static class PublishDraft implements McpTool {
        private final LearningTools tools;

        @Override
        public McpSchema.Tool definition() {
            return tools.change(
                    "publish_learning_draft",
                    "Publish a learning draft",
                    "Publishes the draft of a competency or practice. People read its words from now on, "
                            + "and a new entry comes into use. Name the revision from get_learning_draft. A practice "
                            + "needs a summary and a page, a competency needs a summary. Show the admin the text "
                            + "before you publish it. The earlier words stay as a version: go back with "
                            + "use_learning_version.",
                    REVISION_INPUT,
                    ENTRY,
                    McpTools.Effect.CHANGES);
        }

        @Override
        @RequireAtLeastWorkspaceAdmin
        @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "LEARNING_ENTRY")
        public McpSchema.CallToolResult call(Map<String, Object> arguments) {
            return tools.changed(arguments, key -> tools.entries.publish(ctx(), key, revision(arguments)));
        }
    }

    @Component
    @ConditionalOnServerRole
    @ConditionalOnBooleanProperty("hephaestus.mcp.enabled")
    @McpToolFor(controller = LearningEntryController.class, method = "versions", scope = McpScope.PRACTICES_READ)
    @RequiredArgsConstructor
    static class ListVersions implements McpTool {
        private final LearningTools tools;

        @Override
        public McpSchema.Tool definition() {
            return tools.read(
                    "list_learning_versions",
                    "List published versions",
                    "Lists the published versions of a competency or practice, newest first, 20 to a page. "
                            + "current marks the one that people read. fromCatalog marks a text of the catalog. "
                            + "get_learning_version returns its text, and use_learning_version puts one in use.",
                    KEY_PAGE_INPUT,
                    page("versions", VERSION));
        }

        @Override
        @RequireAtLeastWorkspaceAdmin
        public McpSchema.CallToolResult call(Map<String, Object> arguments) {
            return page(
                    "versions",
                    tools.entries.versions(ctx(), key(arguments)).stream()
                            .map(PublishedVersion::of)
                            .toList(),
                    arguments);
        }
    }

    @Component
    @ConditionalOnServerRole
    @ConditionalOnBooleanProperty("hephaestus.mcp.enabled")
    @McpToolFor(controller = LearningEntryController.class, method = "version", scope = McpScope.PRACTICES_READ)
    @RequiredArgsConstructor
    static class GetVersion implements McpTool {
        private final LearningTools tools;

        @Override
        public McpSchema.Tool definition() {
            return tools.read(
                    "get_learning_version",
                    "Get a published version",
                    "Returns the words of a published version of a competency or practice: name, summary, page "
                            + "in Markdown and the names of its pictures. Pass picture to get the SVG of one "
                            + "picture. list_learning_versions has the numbers.",
                    VERSION_WORDS_INPUT,
                    WORDS);
        }

        @Override
        @RequireAtLeastWorkspaceAdmin
        public McpSchema.CallToolResult call(Map<String, Object> arguments) {
            var version = tools.entries.version(ctx(), key(arguments), McpTools.optionalInt(arguments, "number", 0));
            return tools.words(arguments, version, version.pictures());
        }
    }

    @Component
    @ConditionalOnServerRole
    @ConditionalOnBooleanProperty("hephaestus.mcp.enabled")
    @McpToolFor(controller = LearningEntryController.class, method = "use", scope = McpScope.PRACTICES_PUBLISH)
    @RequiredArgsConstructor
    static class UseVersion implements McpTool {
        private final LearningTools tools;

        @Override
        public McpSchema.Tool definition() {
            return tools.change(
                    "use_learning_version",
                    "Use a published version",
                    "Puts a published version of a competency or practice in use, an older or a newer one. "
                            + "People read its words from now on. A draft stays as it is. currentVersion is the one in "
                            + "use. If another one came into use since, nothing changes. Undo it with the two "
                            + "numbers exchanged.",
                    VERSION_INPUT,
                    ENTRY,
                    McpTools.Effect.CHANGES);
        }

        @Override
        @RequireAtLeastWorkspaceAdmin
        @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "LEARNING_ENTRY")
        public McpSchema.CallToolResult call(Map<String, Object> arguments) {
            return tools.changed(
                    arguments,
                    key -> tools.entries.use(
                            ctx(),
                            key,
                            McpTools.optionalInt(arguments, "number", 0),
                            McpTools.optionalInt(arguments, "currentVersion", 0)));
        }
    }

    @Component
    @ConditionalOnServerRole
    @ConditionalOnBooleanProperty("hephaestus.mcp.enabled")
    @McpToolFor(controller = LearningEntryController.class, method = "state", scope = McpScope.PRACTICES_WRITE)
    @RequiredArgsConstructor
    static class SetState implements McpTool {
        private final LearningTools tools;

        @Override
        public McpSchema.Tool definition() {
            return tools.change(
                    "set_learning_entry_state",
                    "Archive a competency or practice",
                    "Archives a published competency or practice, or brings it back. People no longer find "
                            + "an archived entry in the lists, and what names it already still opens it. A practice "
                            + "without another competency in use is then listed under Other. Undo it with this tool "
                            + "and the other state.",
                    STATE_INPUT,
                    ENTRY,
                    McpTools.Effect.CHANGES);
        }

        @Override
        @RequireAtLeastWorkspaceAdmin
        @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "LEARNING_ENTRY")
        public McpSchema.CallToolResult call(Map<String, Object> arguments) {
            var request = tools.input(
                    Map.of("state", McpTools.requiredString(arguments, "state")), SetLearningStateRequestDTO.class);
            return tools.changed(arguments, key -> tools.entries.setState(ctx(), key, request.state()));
        }
    }

    @Component
    @ConditionalOnServerRole
    @ConditionalOnBooleanProperty("hephaestus.mcp.enabled")
    @McpToolFor(controller = LearningEntryController.class, method = "delete", scope = McpScope.PRACTICES_WRITE)
    @RequiredArgsConstructor
    static class DeleteEntry implements McpTool {
        private final LearningTools tools;

        @Override
        public McpSchema.Tool definition() {
            return tools.change(
                    "delete_learning_entry",
                    "Delete a competency or practice",
                    "Deletes a competency or practice with its draft, all versions and all pictures. "
                            + "Nothing brings them back. The practices of a deleted competency stay, and members "
                            + "keep their goals for it with the name that they chose. Name currentVersion and draftRevision as "
                            + "list_learning_entries returned them. If one changed since, nothing goes. An entry "
                            + "that a criterion, a Check or a Finding names cannot go: archive it with "
                            + "set_learning_entry_state. Ask the admin first.",
                    DELETE_INPUT,
                    DELETED,
                    McpTools.Effect.REMOVES);
        }

        @Override
        @RequireAtLeastWorkspaceAdmin
        @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "LEARNING_ENTRY")
        public McpSchema.CallToolResult call(Map<String, Object> arguments) {
            tools.entries.delete(
                    ctx(), key(arguments), number(arguments, "currentVersion"), number(arguments, "draftRevision"));
            return McpTools.result(Map.of("key", key(arguments), "deleted", true));
        }
    }

    @Component
    @ConditionalOnServerRole
    @ConditionalOnBooleanProperty("hephaestus.mcp.enabled")
    @McpToolFor(controller = LearningEntryController.class, method = "competencies", scope = McpScope.PRACTICES_WRITE)
    @RequiredArgsConstructor
    static class SetCompetencies implements McpTool {
        private final LearningTools tools;

        @Override
        public McpSchema.Tool definition() {
            return tools.change(
                    "set_material_competencies",
                    "Set the competencies of a practice",
                    "Says which competencies a practice explains. It comes last in each new one. from lists "
                            + "its competencies as list_learning_entries returned them, in any order. If they changed "
                            + "since, nothing changes. Undo it with from and to exchanged.",
                    KEYS_INPUT,
                    ENTRY,
                    McpTools.Effect.CHANGES);
        }

        @Override
        @RequireAtLeastWorkspaceAdmin
        @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "LEARNING_ENTRY")
        public McpSchema.CallToolResult call(Map<String, Object> arguments) {
            var request = tools.keys(arguments);
            return tools.changed(
                    arguments, key -> tools.entries.setCompetencies(ctx(), key, request.from(), request.to()));
        }
    }

    @Component
    @ConditionalOnServerRole
    @ConditionalOnBooleanProperty("hephaestus.mcp.enabled")
    @McpToolFor(controller = CompetencyController.class, method = "material", scope = McpScope.PRACTICES_WRITE)
    @RequiredArgsConstructor
    static class SetMaterial implements McpTool {
        private final LearningTools tools;

        @Override
        public McpSchema.Tool definition() {
            return tools.change(
                    "set_competency_material",
                    "Set what explains a competency",
                    "Says which practices explain a competency, in the order that people read them. from "
                            + "lists its material as list_learning_entries returned it, in the same order. If it "
                            + "changed since, nothing changes. Undo it with from and to exchanged.",
                    KEYS_INPUT,
                    ENTRY,
                    McpTools.Effect.CHANGES);
        }

        @Override
        @RequireAtLeastWorkspaceAdmin
        @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "LEARNING_ENTRY")
        public McpSchema.CallToolResult call(Map<String, Object> arguments) {
            var request = tools.keys(arguments);
            return tools.changed(
                    arguments, key -> tools.competencies.setMaterial(ctx(), key, request.from(), request.to()));
        }
    }

    @Component
    @ConditionalOnServerRole
    @ConditionalOnBooleanProperty("hephaestus.mcp.enabled")
    @McpToolFor(controller = CompetencyController.class, method = "order", scope = McpScope.PRACTICES_WRITE)
    @RequiredArgsConstructor
    static class SetOrder implements McpTool {
        private final LearningTools tools;

        @Override
        public McpSchema.Tool definition() {
            return tools.change(
                    "set_competency_order",
                    "Set the order of the competencies",
                    "Puts the competencies in a new order. from lists the keys of all competencies as "
                            + "list_learning_entries with kind COMPETENCY returned them, from every page and in the "
                            + "same order. to has the same keys in the new order. Undo it with from and to exchanged.",
                    ORDER_INPUT,
                    ORDER,
                    McpTools.Effect.CHANGES);
        }

        @Override
        @RequireAtLeastWorkspaceAdmin
        @AuditExempt(reason = "Order changes presentation only")
        public McpSchema.CallToolResult call(Map<String, Object> arguments) {
            var request = tools.keys(arguments);
            tools.competencies.setOrder(ctx(), request.from(), request.to());
            return McpTools.result(Map.of("competencies", request.to()));
        }
    }

    @Component
    @ConditionalOnServerRole
    @ConditionalOnBooleanProperty("hephaestus.mcp.enabled")
    @McpToolFor(controller = CompetencyController.class, method = "look", scope = McpScope.PRACTICES_WRITE)
    @RequiredArgsConstructor
    static class SetLook implements McpTool {
        private final LearningTools tools;

        @Override
        public McpSchema.Tool definition() {
            return tools.change(
                    "set_competency_look",
                    "Set the icon and color of a competency",
                    "Changes the icon and the color of a competency. null takes one away. "
                            + "get_learning_entry returns the ones in use, so undo it with this tool and those "
                            + "values.",
                    LOOK_INPUT,
                    ENTRY,
                    McpTools.Effect.CHANGES);
        }

        @Override
        @RequireAtLeastWorkspaceAdmin
        @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "LEARNING_ENTRY")
        public McpSchema.CallToolResult call(Map<String, Object> arguments) {
            var look = new HashMap<String, Object>();
            look.put("icon", arguments.get("icon"));
            look.put("color", arguments.get("color"));
            var request = tools.input(look, UpdateCompetencyLookRequestDTO.class);
            return tools.changed(
                    arguments, key -> tools.competencies.setLook(ctx(), key, request.icon(), request.color()));
        }
    }
}
