package de.tum.cit.aet.hephaestus.calibration.mcp;

import de.tum.cit.aet.hephaestus.accounts.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.access.RateLimited;
import de.tum.cit.aet.hephaestus.accounts.audited.AuditExempt;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.McpWriteAccess;
import de.tum.cit.aet.hephaestus.accounts.mcp.McpScope;
import de.tum.cit.aet.hephaestus.accounts.mcp.McpTool;
import de.tum.cit.aet.hephaestus.accounts.mcp.McpToolFor;
import de.tum.cit.aet.hephaestus.accounts.mcp.McpTools;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonAct;
import de.tum.cit.aet.hephaestus.calibration.review.CalibrationController;
import de.tum.cit.aet.hephaestus.calibration.review.CalibrationOperations;
import de.tum.cit.aet.hephaestus.calibration.review.TestCaseOperations;
import de.tum.cit.aet.hephaestus.calibration.review.dto.CalibrationDTO;
import de.tum.cit.aet.hephaestus.calibration.review.dto.StartTrialRequestDTO;
import de.tum.cit.aet.hephaestus.platform.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContextHolder;
import io.modelcontextprotocol.spec.McpSchema;
import jakarta.validation.Validator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** Each binding declares the scope and audit policy of the operation it calls. */
@Component
@ConditionalOnServerRole
@ConditionalOnBooleanProperty("hephaestus.mcp.enabled")
@ConditionalOnProperty("hephaestus.runtime.url")
@RequiredArgsConstructor
class CalibrationTools {
    private final CalibrationOperations operations;
    private final TestCaseOperations testCases;
    private final McpWriteAccess grants;
    private final Validator validator;
    private final JsonMapper json;

    private static long workspace() {
        return WorkspaceContextHolder.getContext().id();
    }

    private static long account() {
        return PersonAct.fromPrincipal().requireSelf();
    }

    private <T> T input(Map<String, Object> args, Class<T> type) {
        var fields = new LinkedHashMap<>(args);
        fields.remove("cursor");
        return McpTools.input(McpTools.withNulls(json), validator, fields, type);
    }

    private McpSchema.CallToolResult read(Map<String, Object> args, Object value, String... keys) {
        var fields = new LinkedHashMap<>(McpTools.fields(json, value));
        if (keys.length > 0) fields.keySet().retainAll(Set.of(keys));
        return McpTools.detail(json, fields, args);
    }

    private McpSchema.CallToolResult receipt(Object value, String... keys) {
        var fields = new LinkedHashMap<>(McpTools.fields(json, value));
        fields.keySet().retainAll(Set.of(keys));
        return McpTools.result(fields);
    }

    private McpSchema.Tool describe(String name, String title, String schema, boolean read) {
        return describe(name, title, schema, read ? null : McpTools.Effect.ADDS);
    }

    /** A tool without an effect only reads. */
    private McpSchema.Tool describe(String name, String title, String schema, McpTools.@Nullable Effect effect) {
        String description = title + "." + McpTools.OUTSIDE_TEXT;
        String output = "{\"type\":\"object\"}";
        if (effect == null)
            return McpTools.readTool(json, name, title, description + McpTools.DETAIL_PAGING, schema, output);
        return McpTools.writeTool(json, new McpTools.Text(name, title, description), schema, output, effect);
    }

    private static UUID caseId(Map<String, Object> args) {
        try {
            return UUID.fromString(McpTools.requiredString(args, "caseId"));
        } catch (IllegalArgumentException invalid) {
            throw new InvalidInputException("Give the caseId of a test case.", invalid);
        }
    }

    private static final String WORKFLOW = """
        {"type":"object","additionalProperties":false,"required":["workflow"],"properties":{"workflow":{"type":"string","pattern":"^[a-z0-9][a-z0-9-]{0,63}$"},"version":{"type":"string","pattern":"^[1-9][0-9]{0,17}$"},"cursor":{"type":"string"}}}
        """;

    private static final String COMPARE = """
        {"type":"object","additionalProperties":false,"required":["workflow","version","from"],"properties":{"workflow":{"type":"string","pattern":"^[a-z0-9][a-z0-9-]{0,63}$"},"version":{"type":"string","pattern":"^[1-9][0-9]{0,17}$"},"from":{"type":"string","pattern":"^[1-9][0-9]{0,17}$"},"cursor":{"type":"string"}}}
        """;

    private static final String SETTING = """
        {"type":"object","additionalProperties":false,"required":["workflow","revision","mode","cases","requireRepair"],"properties":{"workflow":{"type":"string","pattern":"^[a-z0-9][a-z0-9-]{0,63}$"},"revision":{"type":"integer","minimum":0},"mode":{"type":"string","enum":["manual","automatic"]},"cases":{"type":"array","maxItems":32,"items":{"type":"object","additionalProperties":false,"required":["id","expectationVersion"],"properties":{"id":{"type":"string","format":"uuid"},"expectationVersion":{"type":"string"}}}},"requireRepair":{"type":"boolean"},"maxCostUsd":{"type":"number","exclusiveMinimum":0}}}
        """;

    private static final String ADOPT = """
        {"type":"object","additionalProperties":false,"required":["workflow","expectedSetting","version","runs","practices"],"properties":{"workflow":{"type":"string","pattern":"^[a-z0-9][a-z0-9-]{0,63}$"},"expectedSetting":{"type":"integer","minimum":0},"expectedActive":{"type":"string","pattern":"^[1-9][0-9]{0,17}$"},"version":{"type":"string","pattern":"^[1-9][0-9]{0,17}$"},"runs":{"type":"array","items":{"type":"string","format":"uuid"},"maxItems":64},"practices":{"type":"object","additionalProperties":{"type":"string"}}}}
        """;

    private static final String EDIT = """
        {"type":"object","additionalProperties":false,"required":["workflow","draftRevision","op","practices"],"properties":{"workflow":{"type":"string","pattern":"^[a-z0-9][a-z0-9-]{0,63}$"},"draftRevision":{"type":"integer","minimum":0},"expectedVersion":{"type":"string","pattern":"^[1-9][0-9]{0,17}$"},"op":{"type":"string","enum":["write","replace","restore"]},"files":{"type":"object","additionalProperties":false,"properties":{"workflow.ts":{"type":"string"}}},"path":{"type":"string"},"find":{"type":"string"},"replacement":{"type":"string"},"version":{"type":"string","pattern":"^[1-9][0-9]{0,17}$"},"practices":{"type":"object","additionalProperties":{"type":"string"}}}}
        """;

    private static final String OPEN = """
        {"type":"object","additionalProperties":false,"required":["workflow","requestKey"],"properties":{"workflow":{"type":"string","pattern":"^[a-z0-9][a-z0-9-]{0,63}$"},"caseId":{"type":"string","format":"uuid"},"sourceRun":{"type":"string","format":"uuid"},"requestKey":{"type":"string","format":"uuid"}}}
        """;

    private static final String SESSION = """
        {"type":"object","additionalProperties":false,"required":["sessionId"],"properties":{"sessionId":{"type":"string","format":"uuid"}}}
        """;

    private static final String INSPECT = """
        {"type":"object","additionalProperties":false,"required":["sessionId"],"properties":{"sessionId":{"type":"string","format":"uuid"},"cursor":{"type":"string"}}}
        """;

    private static final String STEER = """
        {"type":"object","additionalProperties":false,"required":["sessionId","text","requestKey"],"properties":{"sessionId":{"type":"string","format":"uuid"},"text":{"type":"string","maxLength":16384},"requestKey":{"type":"string","format":"uuid"}}}
        """;

    private static final String TRYVERSION = """
        {"type":"object","additionalProperties":false,"required":["sessionId","workflow","version","caseId","practiceVersion","mode","requestKey"],"properties":{"sessionId":{"type":"string","format":"uuid"},"workflow":{"type":"string","pattern":"^[a-z0-9][a-z0-9-]{0,63}$"},"version":{"type":"string","pattern":"^[1-9][0-9]{0,17}$"},"caseId":{"type":"string","format":"uuid"},"practiceVersion":{"type":"string","pattern":"^[1-9][0-9]{0,17}$"},"mode":{"type":"string","enum":["full","step","from","fault","probe"]},"sourceRun":{"type":"string","format":"uuid"},"path":{"type":"string"},"source":{"type":"string"},"requestKey":{"type":"string","format":"uuid"}}}
        """;

    @Component
    @ConditionalOnServerRole
    @ConditionalOnBooleanProperty("hephaestus.mcp.enabled")
    @ConditionalOnProperty("hephaestus.runtime.url")
    @McpToolFor(controller = CalibrationController.class, method = "open", scope = McpScope.PRACTICES_WRITE)
    @RequiredArgsConstructor
    static class Open implements McpTool {
        private final CalibrationTools tools;

        @Override
        public McpSchema.Tool definition() {
            return tools.describe("open_calibration", "Open a private Calibration session", OPEN, false);
        }

        @Override
        @RequireAtLeastWorkspaceAdmin
        @RateLimited(RateLimit.START_WORK)
        @AuditExempt(reason = "Private calibration work changes no workspace settings")
        public McpSchema.CallToolResult call(Map<String, Object> args) {
            var value = tools.operations.open(workspace(), account(), tools.input(args, CalibrationDTO.OpenDTO.class));
            return tools.receipt(value, "sessionId", "workflow", "state", "position");
        }
    }

    @Component
    @ConditionalOnServerRole
    @ConditionalOnBooleanProperty("hephaestus.mcp.enabled")
    @ConditionalOnProperty("hephaestus.runtime.url")
    @McpToolFor(
            controller = CalibrationController.class,
            method = "session",
            scope = McpScope.PRACTICES_WRITE,
            savesNothing = true)
    @RequiredArgsConstructor
    static class Inspect implements McpTool {
        private final CalibrationTools tools;

        @Override
        public McpSchema.Tool definition() {
            return tools.describe("inspect_calibration", "Read your Calibration session", INSPECT, true);
        }

        @Override
        @RequireAtLeastWorkspaceAdmin
        @RateLimited(RateLimit.START_WORK)
        @AuditExempt(reason = "Private calibration work changes no workspace settings")
        public McpSchema.CallToolResult call(Map<String, Object> args) {
            var value = tools.operations.session(
                    workspace(), account(), tools.input(args, CalibrationDTO.SessionDTO.class));
            tools.grants.requireCurrentAdmin(
                    workspace(), WorkspaceContextHolder.getContext().slug(), account());
            return tools.read(args, value);
        }
    }

    @Component
    @ConditionalOnServerRole
    @ConditionalOnBooleanProperty("hephaestus.mcp.enabled")
    @ConditionalOnProperty("hephaestus.runtime.url")
    @McpToolFor(controller = CalibrationController.class, method = "steer", scope = McpScope.PRACTICES_WRITE)
    @RequiredArgsConstructor
    static class Steer implements McpTool {
        private final CalibrationTools tools;

        @Override
        public McpSchema.Tool definition() {
            return tools.describe("steer_calibration", "Send an instruction to your session", STEER, false);
        }

        @Override
        @RequireAtLeastWorkspaceAdmin
        @RateLimited(RateLimit.START_WORK)
        @AuditExempt(reason = "Private calibration work changes no workspace settings")
        public McpSchema.CallToolResult call(Map<String, Object> args) {
            var value =
                    tools.operations.steer(workspace(), account(), tools.input(args, CalibrationDTO.SteerDTO.class));
            return tools.receipt(value, "sessionId", "workflow", "state", "position");
        }
    }

    @Component
    @ConditionalOnServerRole
    @ConditionalOnBooleanProperty("hephaestus.mcp.enabled")
    @ConditionalOnProperty("hephaestus.runtime.url")
    @McpToolFor(controller = CalibrationController.class, method = "stop", scope = McpScope.PRACTICES_WRITE)
    @RequiredArgsConstructor
    static class Stop implements McpTool {
        private final CalibrationTools tools;

        @Override
        public McpSchema.Tool definition() {
            return tools.describe("stop_calibration", "Stop active work and keep the session", SESSION, false);
        }

        @Override
        @RequireAtLeastWorkspaceAdmin
        @RateLimited(RateLimit.START_WORK)
        @AuditExempt(reason = "Private calibration work changes no workspace settings")
        public McpSchema.CallToolResult call(Map<String, Object> args) {
            var value =
                    tools.operations.stop(workspace(), account(), tools.input(args, CalibrationDTO.SessionDTO.class));
            return tools.receipt(value, "sessionId", "workflow", "state", "position");
        }
    }

    @Component
    @ConditionalOnServerRole
    @ConditionalOnBooleanProperty("hephaestus.mcp.enabled")
    @ConditionalOnProperty("hephaestus.runtime.url")
    @McpToolFor(controller = CalibrationController.class, method = "resume", scope = McpScope.PRACTICES_WRITE)
    @RequiredArgsConstructor
    static class Resume implements McpTool {
        private final CalibrationTools tools;

        @Override
        public McpSchema.Tool definition() {
            return tools.describe("resume_calibration", "Resume your Calibration session", SESSION, false);
        }

        @Override
        @RequireAtLeastWorkspaceAdmin
        @RateLimited(RateLimit.START_WORK)
        @AuditExempt(reason = "Private calibration work changes no workspace settings")
        public McpSchema.CallToolResult call(Map<String, Object> args) {
            var value =
                    tools.operations.resume(workspace(), account(), tools.input(args, CalibrationDTO.SessionDTO.class));
            return tools.receipt(value, "sessionId", "workflow", "state", "position");
        }
    }

    @Component
    @ConditionalOnServerRole
    @ConditionalOnBooleanProperty("hephaestus.mcp.enabled")
    @ConditionalOnProperty("hephaestus.runtime.url")
    @McpToolFor(controller = CalibrationController.class, method = "tryVersion", scope = McpScope.PRACTICES_WRITE)
    @RequiredArgsConstructor
    static class Run implements McpTool {
        private final CalibrationTools tools;

        @Override
        public McpSchema.Tool definition() {
            return tools.describe("run_calibration", "Run a Test in your session without posting", TRYVERSION, false);
        }

        @Override
        @RequireAtLeastWorkspaceAdmin
        @RateLimited(RateLimit.START_WORK)
        @AuditExempt(reason = "Private calibration work changes no workspace settings")
        public McpSchema.CallToolResult call(Map<String, Object> args) {
            var value = tools.operations.tryVersion(
                    workspace(), account(), tools.input(args, CalibrationDTO.TryVersionDTO.class));
            return tools.receipt(value, "review", "run", "state", "version", "mode");
        }
    }

    @Component
    @ConditionalOnServerRole
    @ConditionalOnBooleanProperty("hephaestus.mcp.enabled")
    @ConditionalOnProperty("hephaestus.runtime.url")
    @McpToolFor(
            controller = CalibrationController.class,
            method = "workflow",
            scope = McpScope.PRACTICES_READ,
            savesNothing = true)
    @RequiredArgsConstructor
    static class Draft implements McpTool {
        private final CalibrationTools tools;

        @Override
        public McpSchema.Tool definition() {
            return tools.describe("get_workflow_draft", "Read workflow files and the draft revision", WORKFLOW, true);
        }

        @Override
        @RequireAtLeastWorkspaceAdmin
        @RateLimited(RateLimit.START_WORK)
        @AuditExempt(reason = "Private calibration work changes no workspace settings")
        public McpSchema.CallToolResult call(Map<String, Object> args) {
            var value = tools.operations.workflow(
                    workspace(), account(), tools.input(args, CalibrationDTO.WorkflowSelectionDTO.class));
            return tools.read(
                    args,
                    value,
                    "workflow",
                    "draft",
                    "draftRevision",
                    "version",
                    "files",
                    "practices",
                    "versions",
                    "active");
        }
    }

    @Component
    @ConditionalOnServerRole
    @ConditionalOnBooleanProperty("hephaestus.mcp.enabled")
    @ConditionalOnProperty("hephaestus.runtime.url")
    @McpToolFor(controller = CalibrationController.class, method = "edit", scope = McpScope.PRACTICES_WRITE)
    @RequiredArgsConstructor
    static class Edit implements McpTool {
        private final CalibrationTools tools;

        @Override
        public McpSchema.Tool definition() {
            return tools.describe(
                    "edit_workflow", "Save a draft against its current revision and practice versions", EDIT, false);
        }

        @Override
        @RequireAtLeastWorkspaceAdmin
        @RateLimited(RateLimit.START_WORK)
        @AuditExempt(reason = "The draft has immutable versions and changes no active workflow")
        public McpSchema.CallToolResult call(Map<String, Object> args) {
            var value = tools.operations.edit(workspace(), account(), tools.input(args, CalibrationDTO.EditDTO.class));
            return tools.receipt(value, "workflow", "state", "active", "draft", "draftRevision");
        }
    }

    @Component
    @ConditionalOnServerRole
    @ConditionalOnBooleanProperty("hephaestus.mcp.enabled")
    @ConditionalOnProperty("hephaestus.runtime.url")
    @McpToolFor(
            controller = CalibrationController.class,
            method = "workflow",
            scope = McpScope.PRACTICES_READ,
            savesNothing = true)
    @RequiredArgsConstructor
    static class Graph implements McpTool {
        private final CalibrationTools tools;

        @Override
        public McpSchema.Tool definition() {
            return tools.describe("get_workflow_graph", "Read the graph of a workflow version", WORKFLOW, true);
        }

        @Override
        @RequireAtLeastWorkspaceAdmin
        @RateLimited(RateLimit.START_WORK)
        @AuditExempt(reason = "Private calibration work changes no workspace settings")
        public McpSchema.CallToolResult call(Map<String, Object> args) {
            var value = tools.operations.workflow(
                    workspace(), account(), tools.input(args, CalibrationDTO.WorkflowSelectionDTO.class));
            return tools.read(args, value, "workflow", "version", "graph");
        }
    }

    @Component
    @ConditionalOnServerRole
    @ConditionalOnBooleanProperty("hephaestus.mcp.enabled")
    @ConditionalOnProperty("hephaestus.runtime.url")
    @McpToolFor(
            controller = CalibrationController.class,
            method = "workflow",
            scope = McpScope.PRACTICES_READ,
            savesNothing = true)
    @RequiredArgsConstructor
    static class Compare implements McpTool {
        private final CalibrationTools tools;

        @Override
        public McpSchema.Tool definition() {
            return tools.describe(
                    "compare_workflow", "Read both versions of the workflow files for comparison", COMPARE, true);
        }

        @Override
        @RequireAtLeastWorkspaceAdmin
        @RateLimited(RateLimit.START_WORK)
        @AuditExempt(reason = "Private calibration work changes no workspace settings")
        public McpSchema.CallToolResult call(Map<String, Object> args) {
            var workflow = McpTools.requiredString(args, "workflow");
            var before = tools.operations.workflow(
                    workspace(),
                    account(),
                    new CalibrationDTO.WorkflowSelectionDTO(workflow, McpTools.requiredString(args, "from")));
            var after = tools.operations.workflow(
                    workspace(),
                    account(),
                    new CalibrationDTO.WorkflowSelectionDTO(workflow, McpTools.requiredString(args, "version")));
            return tools.read(args, Map.of("before", before.files(), "after", after.files()));
        }
    }

    @Component
    @ConditionalOnServerRole
    @ConditionalOnBooleanProperty("hephaestus.mcp.enabled")
    @ConditionalOnProperty("hephaestus.runtime.url")
    @McpToolFor(
            controller = CalibrationController.class,
            method = "workflow",
            scope = McpScope.PRACTICES_READ,
            savesNothing = true)
    @RequiredArgsConstructor
    static class Adoption implements McpTool {
        private final CalibrationTools tools;

        @Override
        public McpSchema.Tool definition() {
            return tools.describe("get_workflow_adoption", "Read the adoption setting and any pause", WORKFLOW, true);
        }

        @Override
        @RequireAtLeastWorkspaceAdmin
        @RateLimited(RateLimit.START_WORK)
        @AuditExempt(reason = "Private calibration work changes no workspace settings")
        public McpSchema.CallToolResult call(Map<String, Object> args) {
            var value = tools.operations.workflow(
                    workspace(), account(), tools.input(args, CalibrationDTO.WorkflowSelectionDTO.class));
            return tools.read(args, value, "workflow", "active", "setting", "paused");
        }
    }

    @Component
    @ConditionalOnServerRole
    @ConditionalOnBooleanProperty("hephaestus.mcp.enabled")
    @ConditionalOnProperty("hephaestus.runtime.url")
    @McpToolFor(controller = CalibrationController.class, method = "setting", scope = McpScope.PRACTICES_PUBLISH)
    @RequiredArgsConstructor
    static class Setting implements McpTool {
        private final CalibrationTools tools;

        @Override
        public McpSchema.Tool definition() {
            return tools.describe("set_workflow_adoption", "Change the adoption setting", SETTING, false);
        }

        @Override
        @RequireAtLeastWorkspaceAdmin
        @RateLimited(RateLimit.START_WORK)
        @AuditExempt(reason = "The workflow history records the decision and the admin")
        public McpSchema.CallToolResult call(Map<String, Object> args) {
            var value = tools.operations.setting(
                    workspace(), account(), tools.input(args, CalibrationDTO.SettingDTO.class));
            return tools.receipt(value, "workflow", "state", "active", "draft", "draftRevision");
        }
    }

    @Component
    @ConditionalOnServerRole
    @ConditionalOnBooleanProperty("hephaestus.mcp.enabled")
    @ConditionalOnProperty("hephaestus.runtime.url")
    @McpToolFor(controller = CalibrationController.class, method = "adopt", scope = McpScope.PRACTICES_PUBLISH)
    @RequiredArgsConstructor
    static class Adopt implements McpTool {
        private final CalibrationTools tools;

        @Override
        public McpSchema.Tool definition() {
            return tools.describe("adopt_workflow", "Put a workflow version in use", ADOPT, false);
        }

        @Override
        @RequireAtLeastWorkspaceAdmin
        @RateLimited(RateLimit.START_WORK)
        @AuditExempt(reason = "The workflow history records the decision and the admin")
        public McpSchema.CallToolResult call(Map<String, Object> args) {
            var value =
                    tools.operations.adopt(workspace(), account(), tools.input(args, CalibrationDTO.AdoptDTO.class));
            return tools.receipt(value, "workflow", "state", "active", "draft", "draftRevision");
        }
    }

    @Component
    @ConditionalOnServerRole
    @ConditionalOnBooleanProperty("hephaestus.mcp.enabled")
    @ConditionalOnProperty("hephaestus.runtime.url")
    @McpToolFor(
            controller = CalibrationController.class,
            method = "workflow",
            scope = McpScope.PRACTICES_READ,
            savesNothing = true)
    @RequiredArgsConstructor
    static class History implements McpTool {
        private final CalibrationTools tools;

        @Override
        public McpSchema.Tool definition() {
            return tools.describe("list_workflow_adoptions", "Read the workflow adoption history", WORKFLOW, true);
        }

        @Override
        @RequireAtLeastWorkspaceAdmin
        @RateLimited(RateLimit.START_WORK)
        @AuditExempt(reason = "Private calibration work changes no workspace settings")
        public McpSchema.CallToolResult call(Map<String, Object> args) {
            var value = tools.operations.workflow(
                    workspace(), account(), tools.input(args, CalibrationDTO.WorkflowSelectionDTO.class));
            return tools.read(args, value, "workflow", "history");
        }
    }

    private static final String CASES = """
        {"type":"object","additionalProperties":false,"properties":{"size":{"type":"integer","minimum":1,"maximum":50},"cursor":{"type":"string"}}}
        """;

    private static final String SAVE_CASE = """
        {"type":"object","additionalProperties":false,"required":["practiceSlug","practiceVersionId"],"properties":{"practiceSlug":{"type":"string","pattern":"^[a-z0-9][a-z0-9-]{0,63}$"},"practiceVersionId":{"type":"string","pattern":"^[1-9][0-9]*$"},"itemId":{"type":"string","pattern":"^[1-9][0-9]*$"},"itemUrl":{"type":"string","maxLength":2048}}}
        """;

    private static final String CASE = """
        {"type":"object","additionalProperties":false,"required":["caseId"],"properties":{"caseId":{"type":"string","format":"uuid"}}}
        """;

    private static final String EXPECTATION = """
        {"type":"object","additionalProperties":false,"required":["caseId","practiceVersion","why","revision"],"properties":{"caseId":{"type":"string","format":"uuid"},"practiceVersion":{"type":"string","pattern":"^[1-9][0-9]{0,17}$"},"about":{"type":"object","additionalProperties":false,"required":["account","role"],"properties":{"account":{"type":"string","pattern":"^[1-9][0-9]{0,17}$"},"role":{"type":"string","maxLength":64}}},"expected":{"type":"string","enum":["MET","NOT_MET","DOES_NOT_APPLY","COULD_NOT_DETERMINE"]},"why":{"type":"string","maxLength":4000},"revision":{"type":"integer","minimum":0}}}
        """;

    private static final String RUN_TESTS = """
        {"type":"object","additionalProperties":false,"required":["workflow","version","cases","requestKey"],"properties":{"workflow":{"type":"string","pattern":"^[a-z0-9][a-z0-9-]{0,63}$"},"version":{"type":"string","pattern":"^[1-9][0-9]{0,17}$"},"cases":{"type":"array","minItems":1,"maxItems":32,"items":{"type":"string","format":"uuid"}},"requestKey":{"type":"string","format":"uuid"}}}
        """;

    private static final String TEST_REPORT = """
        {"type":"object","additionalProperties":false,"required":["workflow","version","cases"],"properties":{"workflow":{"type":"string","pattern":"^[a-z0-9][a-z0-9-]{0,63}$"},"version":{"type":"string","pattern":"^[1-9][0-9]{0,17}$"},"cases":{"type":"array","maxItems":64,"items":{"type":"string","format":"uuid"}},"cursor":{"type":"string"}}}
        """;

    @Component
    @ConditionalOnServerRole
    @ConditionalOnBooleanProperty("hephaestus.mcp.enabled")
    @ConditionalOnProperty("hephaestus.runtime.url")
    @McpToolFor(
            controller = CalibrationController.class,
            method = "listTestCases",
            scope = McpScope.PRACTICES_READ,
            savesNothing = true)
    @RequiredArgsConstructor
    static class TestCases implements McpTool {
        private final CalibrationTools tools;

        @Override
        public McpSchema.Tool definition() {
            return tools.describe(
                    "list_test_cases",
                    "List the test cases of this workspace that you may open, with each expected answer and its revision",
                    CASES,
                    null);
        }

        @Override
        @RequireAtLeastWorkspaceAdmin
        @RateLimited(RateLimit.START_WORK)
        @AuditExempt(reason = "A read of test cases changes nothing")
        public McpSchema.CallToolResult call(Map<String, Object> args) {
            int size = args.get("size") instanceof Number n ? Math.clamp(n.intValue(), 1, 50) : 20;
            var cursor = args.containsKey("cursor") ? McpTools.requiredString(args, "cursor") : null;
            return McpTools.result(
                    McpTools.fields(tools.json, tools.testCases.listTestCases(workspace(), account(), cursor, size)));
        }
    }

    @Component
    @ConditionalOnServerRole
    @ConditionalOnBooleanProperty("hephaestus.mcp.enabled")
    @ConditionalOnProperty("hephaestus.runtime.url")
    @McpToolFor(controller = CalibrationController.class, method = "saveTestCase", scope = McpScope.PRACTICES_WRITE)
    @RequiredArgsConstructor
    static class SaveTestCase implements McpTool {
        private final CalibrationTools tools;

        @Override
        public McpSchema.Tool definition() {
            return tools.describe(
                    "save_test_case",
                    "Save work as a test case of this workspace. Give the practice version that chooses its sources, and the item ID or its address. No test starts",
                    SAVE_CASE,
                    McpTools.Effect.ADDS);
        }

        @Override
        @RequireAtLeastWorkspaceAdmin
        @RateLimited(RateLimit.START_WORK)
        @AuditExempt(reason = "A test case changes no workspace settings and no review")
        public McpSchema.CallToolResult call(Map<String, Object> args) {
            var value =
                    tools.testCases.saveTestCase(workspace(), account(), tools.input(args, StartTrialRequestDTO.class));
            return tools.receipt(value, "id", "itemId", "itemVersion", "expiresAt", "expectations");
        }
    }

    @Component
    @ConditionalOnServerRole
    @ConditionalOnBooleanProperty("hephaestus.mcp.enabled")
    @ConditionalOnProperty("hephaestus.runtime.url")
    @McpToolFor(controller = CalibrationController.class, method = "deleteTestCase", scope = McpScope.PRACTICES_WRITE)
    @RequiredArgsConstructor
    static class DeleteTestCase implements McpTool {
        private final CalibrationTools tools;

        @Override
        public McpSchema.Tool definition() {
            return tools.describe(
                    "delete_test_case",
                    "Delete a test case with its saved work and expected answers",
                    CASE,
                    McpTools.Effect.REMOVES);
        }

        @Override
        @RequireAtLeastWorkspaceAdmin
        @RateLimited(RateLimit.START_WORK)
        @AuditExempt(reason = "A test case changes no workspace settings and no review")
        public McpSchema.CallToolResult call(Map<String, Object> args) {
            var id = caseId(args);
            tools.testCases.deleteTestCase(workspace(), account(), id);
            return McpTools.result(Map.of("deleted", true));
        }
    }

    @Component
    @ConditionalOnServerRole
    @ConditionalOnBooleanProperty("hephaestus.mcp.enabled")
    @ConditionalOnProperty("hephaestus.runtime.url")
    @McpToolFor(controller = CalibrationController.class, method = "setExpectation", scope = McpScope.PRACTICES_WRITE)
    @RequiredArgsConstructor
    static class SetExpectation implements McpTool {
        private final CalibrationTools tools;

        @Override
        public McpSchema.Tool definition() {
            return tools.describe(
                    "set_expected_answer",
                    "Set what a practice must find on a test case, and why. Send the revision that you read, or 0 if there was none. On a conflict nothing changed and the answer carries the other admin's expectation",
                    EXPECTATION,
                    McpTools.Effect.CHANGES);
        }

        @Override
        @RequireAtLeastWorkspaceAdmin
        @RateLimited(RateLimit.START_WORK)
        @AuditExempt(reason = "The expectation records who changed it and its revision")
        public McpSchema.CallToolResult call(Map<String, Object> args) {
            var id = caseId(args);
            var fields = new LinkedHashMap<>(args);
            fields.remove("caseId");
            var value = tools.testCases.setExpectation(
                    workspace(), account(), id, tools.input(fields, CalibrationDTO.ExpectationRequestDTO.class));
            return McpTools.result(McpTools.fields(tools.json, value));
        }
    }

    @Component
    @ConditionalOnServerRole
    @ConditionalOnBooleanProperty("hephaestus.mcp.enabled")
    @ConditionalOnProperty("hephaestus.runtime.url")
    @McpToolFor(controller = CalibrationController.class, method = "runTests", scope = McpScope.PRACTICES_WRITE)
    @RequiredArgsConstructor
    static class RunTests implements McpTool {
        private final CalibrationTools tools;

        @Override
        public McpSchema.Tool definition() {
            return tools.describe(
                    "run_workflow_tests",
                    "Run a workflow version on test cases without posting. Each case is tested for each practice it has an expectation for. Read get_workflow_test_report until no test is queued or running",
                    RUN_TESTS,
                    McpTools.Effect.ADDS);
        }

        @Override
        @RequireAtLeastWorkspaceAdmin
        @RateLimited(RateLimit.START_WORK)
        @AuditExempt(reason = "A test posts nothing and records no review result")
        public McpSchema.CallToolResult call(Map<String, Object> args) {
            var value = tools.testCases.runTests(
                    workspace(), account(), tools.input(args, CalibrationDTO.RunTestsDTO.class));
            return McpTools.result(McpTools.fields(tools.json, value));
        }
    }

    @Component
    @ConditionalOnServerRole
    @ConditionalOnBooleanProperty("hephaestus.mcp.enabled")
    @ConditionalOnProperty("hephaestus.runtime.url")
    @McpToolFor(
            controller = CalibrationController.class,
            method = "testReport",
            scope = McpScope.PRACTICES_READ,
            savesNothing = true)
    @RequiredArgsConstructor
    static class TestReport implements McpTool {
        private final CalibrationTools tools;

        @Override
        public McpSchema.Tool definition() {
            return tools.describe(
                    "get_workflow_test_report",
                    "Read what the newest tests of a workflow version found beside each expected answer: now right, now wrong, still right or still wrong",
                    TEST_REPORT,
                    null);
        }

        @Override
        @RequireAtLeastWorkspaceAdmin
        @RateLimited(RateLimit.START_WORK)
        @AuditExempt(reason = "A read of tests changes nothing")
        public McpSchema.CallToolResult call(Map<String, Object> args) {
            var value = tools.testCases.testReport(
                    workspace(), account(), tools.input(args, CalibrationDTO.TestReportRequestDTO.class));
            tools.grants.requireCurrentAdmin(
                    workspace(), WorkspaceContextHolder.getContext().slug(), account());
            return tools.read(args, value);
        }
    }
}
