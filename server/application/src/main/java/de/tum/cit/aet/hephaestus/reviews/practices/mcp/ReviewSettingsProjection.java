package de.tum.cit.aet.hephaestus.reviews.practices.mcp;

import de.tum.cit.aet.hephaestus.workspaces.practices.review.PracticeReviewSettingsDTO;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * The workspace's review settings, as {@code get_review_settings} and every tool that changes them return them, under
 * ADR 0110 § Data contract.
 */
record ReviewSettingsProjection(
        String etag,
        String deliveryStatus,
        String defaultFeedbackMode,
        @Nullable String defaultFeedbackModeOverride,
        boolean workCopyEnabled,
        boolean deliverToMerged,
        int cooldownMinutes,
        Scope reviewScope,
        Summary scopeSummary) {

    static final String SCHEMA = """
            {"type": "object", "additionalProperties": false,
             "required": ["etag", "deliveryStatus", "defaultFeedbackMode", "defaultFeedbackModeOverride", "workCopyEnabled", "deliverToMerged", "cooldownMinutes", "reviewScope", "scopeSummary"],
             "properties": {
               "etag": {"type": "string", "description": "Send this with a change to the settings"},
               "deliveryStatus": {"type": "string", "description": "ACTIVE, or PAUSED when no new feedback leaves"},
               "defaultFeedbackMode": {"type": "string"},
               "defaultFeedbackModeOverride": {"type": ["string", "null"], "description": "The workspace's own default; null inherits the instance's"},
               "workCopyEnabled": {"type": "boolean", "description": "Whether the workspace default lets a copy appear on the work. A default with no stored mode has it off"},
               "deliverToMerged": {"type": "boolean"}, "cooldownMinutes": {"type": "integer"},
               "reviewScope": {"type": "object", "required": ["repositories", "people", "selectedRepositories", "accountIds"], "additionalProperties": false,
                 "properties": {"repositories": {"type": "string"}, "people": {"type": "string"},
                   "selectedRepositories": {"type": "array", "items": {"type": "object", "required": ["repositoryItemId", "baseBranches"], "additionalProperties": false,
                     "properties": {"repositoryItemId": {"type": "string"}, "baseBranches": {"type": "array", "items": {"type": "string"}}}}},
                   "accountIds": {"type": "array", "items": {"type": "string"}}}},
               "scopeSummary": {"type": "object", "required": ["selectedRepositories", "monitoredRepositories", "selectedPeople", "eligiblePeople"], "additionalProperties": false,
                 "properties": {"selectedRepositories": {"type": "integer"}, "monitoredRepositories": {"type": "integer"},
                                "selectedPeople": {"type": "integer"}, "eligiblePeople": {"type": "integer"}}}}}
            """;

    static ReviewSettingsProjection of(PracticeReviewSettingsDTO current) {
        var scope = current.reviewScope();
        var summary = current.scopeSummary();
        var override = current.defaultFeedbackModeOverride();
        return new ReviewSettingsProjection(
                current.etag(),
                current.deliveryStatus().name(),
                current.defaultFeedbackMode().name(),
                override == null ? null : override.name(),
                current.workCopyEnabled(),
                current.deliverToMerged(),
                current.cooldownMinutes(),
                new Scope(
                        scope.repositories().name(),
                        scope.people().name(),
                        scope.selectedRepositories().stream()
                                .map(repository ->
                                        new Repository(repository.repositoryItemId(), repository.baseBranches()))
                                .toList(),
                        scope.accountIds()),
                new Summary(
                        summary.selectedRepositories(),
                        summary.monitoredRepositories(),
                        summary.selectedPeople(),
                        summary.eligiblePeople()));
    }

    record Scope(String repositories, String people, List<Repository> selectedRepositories, List<String> accountIds) {}

    record Repository(String repositoryItemId, List<String> baseBranches) {}

    record Summary(int selectedRepositories, int monitoredRepositories, int selectedPeople, int eligiblePeople) {}
}
