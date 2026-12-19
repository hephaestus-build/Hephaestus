package de.tum.cit.aet.hephaestus.integration.scm.gitlab.issuecomment.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import de.tum.cit.aet.hephaestus.integration.scm.gitlab.common.GitLabEventAction;
import de.tum.cit.aet.hephaestus.integration.scm.gitlab.common.dto.GitLabWebhookProject;
import de.tum.cit.aet.hephaestus.integration.scm.gitlab.common.dto.GitLabWebhookUser;
import org.jspecify.annotations.Nullable;

/**
 * DTO for GitLab note webhook events ({@code object_kind: "note"}). The envelope {@code user} is who acted, which for
 * an edit is the editor. Each {@code author_id} names the author of the note, or of its issue or merge request.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record GitLabNoteEventDTO(
        @JsonProperty("object_kind") String objectKind,
        @JsonProperty("event_type") String eventType,
        @Nullable GitLabWebhookUser user,
        @Nullable GitLabWebhookProject project,
        @JsonProperty("object_attributes") @Nullable NoteAttributes objectAttributes,
        @Nullable EmbeddedIssue issue,
        @Nullable @JsonProperty("merge_request") EmbeddedMergeRequest mergeRequest) {
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record NoteAttributes(
            Long id,
            @Nullable String note,
            @JsonProperty("noteable_type") String noteableType,
            boolean system,
            boolean internal,
            @Nullable Object position,
            String action,
            String url,
            @JsonProperty("created_at") String createdAt,
            @JsonProperty("updated_at") String updatedAt,
            @Nullable @JsonProperty("discussion_id") String discussionId,
            @Nullable String type,
            @Nullable @JsonProperty("author_id") Long authorId) {}

    /** Embedded issue data — enough fields for stub creation if the parent doesn't exist yet. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record EmbeddedIssue(
            Long id,
            Integer iid,
            String title,
            String description,
            String state,
            boolean confidential,
            String url,
            @JsonProperty("created_at") String createdAt,
            @JsonProperty("updated_at") String updatedAt,
            @Nullable @JsonProperty("author_id") Long authorId) {}

    /** Embedded merge request data — enough fields for stub creation if the parent doesn't exist yet. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record EmbeddedMergeRequest(
            Long id,
            Integer iid,
            String title,
            String description,
            String state,
            boolean draft,
            @JsonProperty("source_branch") String sourceBranch,
            @JsonProperty("target_branch") String targetBranch,
            String url,
            @JsonProperty("created_at") String createdAt,
            @JsonProperty("updated_at") String updatedAt,
            @Nullable @JsonProperty("detailed_merge_status") String detailedMergeStatus,
            @Nullable @JsonProperty("author_id") Long authorId) {}

    public boolean isSystemNote() {
        return objectAttributes != null && objectAttributes.system();
    }

    public boolean isInternalNote() {
        return objectAttributes != null && objectAttributes.internal();
    }

    public boolean isConfidentialIssue() {
        return issue != null && issue.confidential();
    }

    public boolean isDiffNote() {
        return objectAttributes != null && objectAttributes.position() != null;
    }

    @Nullable
    public String noteableType() {
        return objectAttributes != null ? objectAttributes.noteableType() : null;
    }

    public GitLabEventAction actionType() {
        if (objectAttributes == null || objectAttributes.action() == null) {
            return GitLabEventAction.UNKNOWN;
        }
        return GitLabEventAction.fromString(objectAttributes.action());
    }
}
