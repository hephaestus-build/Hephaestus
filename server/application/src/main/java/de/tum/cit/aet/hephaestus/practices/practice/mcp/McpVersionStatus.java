package de.tum.cit.aet.hephaestus.practices.practice.mcp;

import com.fasterxml.jackson.annotation.JsonProperty;
import de.tum.cit.aet.hephaestus.practices.version.dto.PracticeVersionStatusDTO;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/** Where a practice version stands, as {@code get_practice} and {@code list_practice_versions} return it. */
public record McpVersionStatus(
        String state,
        String testState,
        @Nullable String trialId,
        Workflow workflow,
        @Nullable String blockedReason) {
    static final String SCHEMA = """
            {"type": "object", "additionalProperties": false,
             "required": ["state", "testState", "trialId", "workflow", "blockedReason"],
             "properties": {
               "state": {"type": "string", "enum": ["DRAFT", "PUBLISHED", "IN_USE"],
                 "description": "IN_USE: new reviews use it, unless the practice is stopped. PUBLISHED: use_practice_version can choose it, also a version that was in use before. DRAFT: saved only, such as a save from the time when the practice was a draft. publish_practice comes first"},
               "testState": {"type": "string", "enum": ["NOT_NEEDED", "NOT_TESTED", "TESTED"],
                 "description": "TESTED: a trial of what this version checks gave an answer. NOT_NEEDED: the check comes from the catalog unchanged, or the version changed nothing that Hephaestus checks"},
               "trialId": {"type": ["string", "null"], "format": "uuid", "description": "The newest trial of the same check, for get_practice_trial, which can refuse the details of a trial that another admin ran"},
               "workflow": {"type": "object", "additionalProperties": false, "required": ["kind", "package"],
                 "properties": {
                   "kind": {"type": "string", "enum": ["STANDARD", "PACKAGE", "MANUAL", "GUIDE"],
                     "description": "What checks the work. STANDARD: Hephaestus follows the practice's text. PACKAGE: Hephaestus runs a workflow package. MANUAL: people review. GUIDE: nobody reviews"},
                   "package": {"type": ["object", "null"], "additionalProperties": false, "required": ["key", "version"],
                     "properties": {"key": {"type": "string"}, "version": {"type": "integer"}},
                     "description": "The workflow package. export_practice returns its files. Null when the version has none"}}},
               "blockedReason": {"type": ["string", "null"], "description": "Why this version cannot be published or used. Null when nothing prevents it"}}}""";

    static McpVersionStatus of(PracticeVersionStatusDTO status) {
        var named = status.workflow().workflowPackage();
        return new McpVersionStatus(
                status.state().name(),
                status.testState().name(),
                status.lastTrialId() == null ? null : status.lastTrialId().toString(),
                new Workflow(
                        status.workflow().kind().name(),
                        named == null
                                ? null
                                : new WorkflowPackage(
                                        named.key(),
                                        Objects.requireNonNull(
                                                named.version(), "a saved version names a saved package"))),
                status.blockedReason());
    }

    public record Workflow(
            String kind, @JsonProperty("package") @Nullable WorkflowPackage workflowPackage) {}

    public record WorkflowPackage(String key, int version) {}
}
