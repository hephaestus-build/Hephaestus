package de.tum.cit.aet.hephaestus.learning.entry.mcp;

import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpTool;
import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpToolFor;
import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpTools;
import de.tum.cit.aet.hephaestus.accounts.signin.grants.McpScope;
import de.tum.cit.aet.hephaestus.learning.entry.catalog.LearningAdoptionController;
import de.tum.cit.aet.hephaestus.learning.entry.catalog.LearningAdoptionService;
import de.tum.cit.aet.hephaestus.learning.entry.catalog.dto.CatalogItemDTO;
import de.tum.cit.aet.hephaestus.learning.entry.catalog.dto.CatalogRefDTO;
import de.tum.cit.aet.hephaestus.learning.entry.catalog.dto.LearningReleaseDTO;
import de.tum.cit.aet.hephaestus.learning.entry.catalog.dto.LearningReleaseDecisionDTO;
import de.tum.cit.aet.hephaestus.learning.entry.catalog.dto.ShownPictureDTO;
import de.tum.cit.aet.hephaestus.learning.entry.catalog.dto.ShownTextDTO;
import de.tum.cit.aet.hephaestus.learning.entry.catalog.dto.TakeOfferedLearningRequestDTO;
import de.tum.cit.aet.hephaestus.learning.entry.dto.LearningPictureDTO;
import de.tum.cit.aet.hephaestus.organizations.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.platform.audit.AuditLedger;
import de.tum.cit.aet.hephaestus.platform.audit.Audited;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import io.modelcontextprotocol.spec.McpSchema;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.stereotype.Component;

/** The tools that take entries of the catalog into the workspace and decide about its newer texts. */
final class LearningCatalogTools {
    private static final String OFFERED = """
            {"type": "object", "additionalProperties": false,
             "required": ["key", "kind", "type", "name", "summary", "taken", "keyInUse", "helpedBy"],
             "properties": {"key": {"type": "string"}, "kind": {"type": "string"}, "type": {"type": "string"}, "name": {"type": "string"},
                            "summary": {"type": "string"}, "taken": {"type": "boolean"}, "keyInUse": {"type": "boolean"},
                            "helpedBy": {"type": "array", "items": {"type": "string"}}}}
            """;
    private static final String RELEASE = """
            {"type": "object", "additionalProperties": false, "required": ["key", "kind", "type", "name", "changedHere", "hasDraft"],
             "properties": {"key": {"type": "string"}, "kind": {"type": "string"}, "type": {"type": "string"}, "name": {"type": "string"},
                            "changedHere": {"type": "boolean"}, "hasDraft": {"type": "boolean"}}}
            """;
    private static final String DECISION_INPUT = """
            {"type": "object", "additionalProperties": false, "required": ["key", "currentVersion", "offeredTag"],
             "properties": {"key": {"type": "string"},
                            "currentVersion": {"type": "integer", "minimum": 1, "description": "From get_learning_release"},
                            "offeredTag": {"type": "string", "description": "From get_learning_release. If one of the texts changed since, nothing changes"}}}
            """;

    private static final String TAKE_INPUT = """
            {"type": "object", "additionalProperties": false, "required": ["key", "offeredTag"],
             "properties": {"key": {"type": "string"},
                            "offeredTag": {"type": "string", "description": "From get_offered_learning. If a text changed since, nothing is taken"}}}
            """;

    private LearningCatalogTools() {}

    private static LearningReleaseDecisionDTO decision(LearningTools tools, Map<String, Object> arguments) {
        return tools.input(
                Map.of(
                        "currentVersion", McpTools.optionalInt(arguments, "currentVersion", 0),
                        "offeredTag", McpTools.requiredString(arguments, "offeredTag")),
                LearningReleaseDecisionDTO.class);
    }

    private static Map<String, Object> words(LearningTools tools, ShownTextDTO text) {
        return tools.words(
                text, text.pictures().stream().map(ShownPictureDTO::fileName).toList());
    }

    record Offered(
            String key,
            String kind,
            String type,
            String name,
            String summary,
            boolean taken,
            boolean keyInUse,
            List<String> helpedBy) {
        static Offered of(CatalogItemDTO item) {
            return new Offered(
                    item.key(),
                    item.kind().name(),
                    item.type().name(),
                    item.name(),
                    item.summary(),
                    item.taken(),
                    item.keyInUse(),
                    item.helpedBy().stream().map(CatalogRefDTO::key).toList());
        }
    }

    private record Release(String key, String kind, String type, String name, boolean changedHere, boolean hasDraft) {
        static Release of(LearningReleaseDTO release) {
            return new Release(
                    release.key(),
                    release.kind().name(),
                    release.type().name(),
                    release.current().name(),
                    release.changedHere(),
                    release.hasDraft());
        }
    }

    @Component
    @ConditionalOnServerRole
    @ConditionalOnBooleanProperty("hephaestus.mcp.enabled")
    @McpToolFor(controller = LearningAdoptionController.class, method = "offered", scope = McpScope.PRACTICES_READ)
    @RequiredArgsConstructor
    static class ListOffered implements McpTool {
        private final LearningTools tools;
        private final LearningAdoptionService adoption;

        @Override
        public McpSchema.Tool definition() {
            return tools.read(
                    "list_offered_learning",
                    "List what the catalog offers",
                    "Lists the outcomes, activities and resources that the catalog offers this workspace, 20 to a "
                            + "page. taken: the workspace has it, perhaps archived or with its own words. keyInUse: "
                            + "the workspace has an entry of its own with this key, so it cannot take this one. "
                            + "get_offered_learning returns its text, and take_from_learning_catalog takes it.",
                    LearningTools.PAGE_INPUT,
                    LearningTools.page("offered", OFFERED));
        }

        @Override
        @RequireAtLeastWorkspaceAdmin
        public McpSchema.CallToolResult call(Map<String, Object> arguments) {
            return LearningTools.page(
                    "offered",
                    adoption.offered(LearningTools.ctx()).stream()
                            .map(Offered::of)
                            .toList(),
                    arguments);
        }
    }

    @Component
    @ConditionalOnServerRole
    @ConditionalOnBooleanProperty("hephaestus.mcp.enabled")
    @McpToolFor(controller = LearningAdoptionController.class, method = "offeredEntry", scope = McpScope.PRACTICES_READ)
    @RequiredArgsConstructor
    static class GetOffered implements McpTool {
        private final LearningTools tools;
        private final LearningAdoptionService adoption;

        @Override
        public McpSchema.Tool definition() {
            return tools.read(
                    "get_offered_learning",
                    "Read a catalog entry",
                    "Returns the whole text of an entry of the catalog: name, summary, page in Markdown, the "
                            + "names of its pictures, doneWhen and minutes of an activity, where a resource is, and the offeredTag that take_from_learning_catalog "
                            + "needs. Pass picture to get the SVG of one picture. Show the text to the admin before "
                            + "you take the entry, because people read it as soon as it is taken. What helps with it "
                            + "comes with it, and each of those entries has its own text.",
                    LearningTools.WORDS_INPUT,
                    LearningTools.WORDS);
        }

        @Override
        @RequireAtLeastWorkspaceAdmin
        public McpSchema.CallToolResult call(Map<String, Object> arguments) {
            var offered = adoption.offered(LearningTools.ctx(), LearningTools.key(arguments));
            var text = offered.text();
            var words = tools.words(text, List.of());
            words.put("offeredTag", offered.offeredTag());
            return tools.words(
                    arguments,
                    words,
                    text.pictures().stream()
                            .map(picture -> new LearningPictureDTO(picture.fileName(), picture.svg()))
                            .toList());
        }
    }

    @Component
    @ConditionalOnServerRole
    @ConditionalOnBooleanProperty("hephaestus.mcp.enabled")
    @McpToolFor(controller = LearningAdoptionController.class, method = "take", scope = McpScope.PRACTICES_PUBLISH)
    @RequiredArgsConstructor
    static class Take implements McpTool {
        private final LearningTools tools;
        private final LearningAdoptionService adoption;

        @Override
        public McpSchema.Tool definition() {
            return tools.change(
                    "take_from_learning_catalog",
                    "Take from the catalog",
                    "Takes an entry of the catalog into use, so people read it at once. It brings everything "
                            + "that helps with it and that the workspace does not have yet, step by step. Undo it "
                            + "with set_learning_entry_state for each new entry.",
                    TAKE_INPUT,
                    LearningTools.ENTRY,
                    McpTools.Effect.ADDS);
        }

        @Override
        @RequireAtLeastWorkspaceAdmin
        @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "LEARNING_ENTRY")
        public McpSchema.CallToolResult call(Map<String, Object> arguments) {
            var request = tools.input(
                    Map.of("offeredTag", McpTools.requiredString(arguments, "offeredTag")),
                    TakeOfferedLearningRequestDTO.class);
            return tools.changed(arguments, key -> adoption.take(LearningTools.ctx(), key, request.offeredTag()));
        }
    }

    @Component
    @ConditionalOnServerRole
    @ConditionalOnBooleanProperty("hephaestus.mcp.enabled")
    @McpToolFor(controller = LearningAdoptionController.class, method = "releases", scope = McpScope.PRACTICES_READ)
    @RequiredArgsConstructor
    static class ListReleases implements McpTool {
        private final LearningTools tools;
        private final LearningAdoptionService adoption;

        @Override
        public McpSchema.Tool definition() {
            return tools.read(
                    "list_learning_releases",
                    "List newer catalog texts",
                    "Lists the entries for which the catalog has a newer text that waits "
                            + "for a decision, 20 to a page. changedHere: the workspace changed the words, and taking "
                            + "the release replaces them. get_learning_release returns the texts to compare.",
                    LearningTools.PAGE_INPUT,
                    LearningTools.page("releases", RELEASE));
        }

        @Override
        @RequireAtLeastWorkspaceAdmin
        public McpSchema.CallToolResult call(Map<String, Object> arguments) {
            return LearningTools.page(
                    "releases",
                    adoption.releases(LearningTools.ctx()).stream()
                            .map(Release::of)
                            .toList(),
                    arguments);
        }
    }

    @Component
    @ConditionalOnServerRole
    @ConditionalOnBooleanProperty("hephaestus.mcp.enabled")
    @McpToolFor(controller = LearningAdoptionController.class, method = "releases", scope = McpScope.PRACTICES_READ)
    @RequiredArgsConstructor
    static class GetRelease implements McpTool {
        private final LearningTools tools;
        private final LearningAdoptionService adoption;

        @Override
        public McpSchema.Tool definition() {
            return tools.read(
                    "get_learning_release",
                    "Compare a newer catalog text",
                    "Returns three texts of an entry: current is what people read now, "
                            + "offered is the newer text of the catalog, and base is the text of the catalog that the "
                            + "workspace last took or declined. picturesDiffer compares current with offered. Show "
                            + "the admin what differs before a decision. take_learning_release and "
                            + "keep_own_learning_text must name currentVersion and offeredTag.",
                    LearningTools.KEY_CURSOR_INPUT,
                    LearningTools.WORDS);
        }

        @Override
        @RequireAtLeastWorkspaceAdmin
        public McpSchema.CallToolResult call(Map<String, Object> arguments) {
            var key = LearningTools.key(arguments);
            var release = adoption.releases(LearningTools.ctx()).stream()
                    .filter(waiting -> waiting.key().equals(key))
                    .findFirst()
                    .orElseThrow(() -> new EntityNotFoundException("Newer catalog text", key));
            var fields = new LinkedHashMap<String, Object>();
            fields.put("key", key);
            fields.put("currentVersion", release.currentVersion());
            fields.put("offeredTag", release.offeredTag());
            fields.put("changedHere", release.changedHere());
            fields.put("hasDraft", release.hasDraft());
            fields.put(
                    "picturesDiffer",
                    !release.current().pictures().equals(release.offered().pictures()));
            fields.put("current", words(tools, release.current()));
            fields.put("offered", words(tools, release.offered()));
            fields.put("base", words(tools, release.base()));
            return tools.detail(fields, arguments);
        }
    }

    @Component
    @ConditionalOnServerRole
    @ConditionalOnBooleanProperty("hephaestus.mcp.enabled")
    @McpToolFor(
            controller = LearningAdoptionController.class,
            method = "takeRelease",
            scope = McpScope.PRACTICES_PUBLISH)
    @RequiredArgsConstructor
    static class TakeRelease implements McpTool {
        private final LearningTools tools;
        private final LearningAdoptionService adoption;

        @Override
        public McpSchema.Tool definition() {
            return tools.change(
                    "take_learning_release",
                    "Take a newer catalog text",
                    "Puts the newer text of the catalog in use. It replaces words that the workspace "
                            + "changed, so show the admin the difference first. The earlier words stay as a version, "
                            + "and a draft stays as it is. Undo it with use_learning_version.",
                    DECISION_INPUT,
                    LearningTools.ENTRY,
                    McpTools.Effect.REPLACES);
        }

        @Override
        @RequireAtLeastWorkspaceAdmin
        @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "LEARNING_ENTRY")
        public McpSchema.CallToolResult call(Map<String, Object> arguments) {
            var decision = decision(tools, arguments);
            return tools.changed(arguments, key -> adoption.takeRelease(LearningTools.ctx(), key, decision));
        }
    }

    @Component
    @ConditionalOnServerRole
    @ConditionalOnBooleanProperty("hephaestus.mcp.enabled")
    @McpToolFor(controller = LearningAdoptionController.class, method = "keepOwn", scope = McpScope.PRACTICES_PUBLISH)
    @RequiredArgsConstructor
    static class KeepOwn implements McpTool {
        private final LearningTools tools;
        private final LearningAdoptionService adoption;

        @Override
        public McpSchema.Tool definition() {
            return tools.change(
                    "keep_own_learning_text",
                    "Keep the text in use",
                    "Declines the newer text of the catalog. People read the same words as before, and the "
                            + "catalog asks again when its text changes. The declined text is stored as a version, so "
                            + "use_learning_version can still put it in use.",
                    DECISION_INPUT,
                    LearningTools.ENTRY,
                    McpTools.Effect.CHANGES);
        }

        @Override
        @RequireAtLeastWorkspaceAdmin
        @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "LEARNING_ENTRY")
        public McpSchema.CallToolResult call(Map<String, Object> arguments) {
            var decision = decision(tools, arguments);
            return tools.changed(arguments, key -> adoption.keepOwn(LearningTools.ctx(), key, decision));
        }
    }
}
