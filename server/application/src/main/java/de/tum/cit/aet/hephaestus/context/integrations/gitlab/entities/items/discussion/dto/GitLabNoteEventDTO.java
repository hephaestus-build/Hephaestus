package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.discussion.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabEventAction;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.dto.GitLabWebhookProject;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.dto.GitLabWebhookUser;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.pullrequest.dto.GitLabMergeRequestEventDTO;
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
        @Nullable @JsonProperty("merge_request") EmbeddedMergeRequest mergeRequest,
        @JsonProperty("project_id") @Nullable Long projectId) {

    public GitLabNoteEventDTO(
            String objectKind,
            String eventType,
            @Nullable GitLabWebhookUser user,
            @Nullable GitLabWebhookProject project,
            @Nullable NoteAttributes objectAttributes,
            @Nullable EmbeddedIssue issue,
            @Nullable EmbeddedMergeRequest mergeRequest) {
        this(objectKind, eventType, user, project, objectAttributes, issue, mergeRequest, null);
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record NoteAttributes(
            Long id,
            @Nullable String note,
            @JsonProperty("noteable_type") String noteableType,
            boolean system,
            boolean internal,
            @Nullable Object position,
            // GitLab moves position with the diff. This one stays where the note was written.
            @JsonProperty("original_position") @Nullable Object originalPosition,
            String action,
            String url,
            @JsonProperty("created_at") String createdAt,
            @JsonProperty("updated_at") String updatedAt,
            @Nullable @JsonProperty("discussion_id") String discussionId,
            @Nullable String type,
            @Nullable @JsonProperty("author_id") Long authorId,
            @JsonProperty("noteable_id") @Nullable Long noteableId,
            @JsonProperty("project_id") @Nullable Long projectId) {}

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
            @Nullable @JsonProperty("author_id") Long authorId,
            @JsonProperty("project_id") @Nullable Long projectId) {}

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
            @Nullable @JsonProperty("author_id") Long authorId,
            @JsonProperty("target_project_id") @Nullable Long targetProjectId,
            @JsonProperty("last_commit") GitLabMergeRequestEventDTO.@Nullable LastCommit lastCommit) {}

    /** The note identifies its parent independently of the embedded issue or merge request. */
    public boolean namesParentIn(long admittedProjectId) {
        var note = objectAttributes;
        if (project == null
                || project.id() == null
                || project.id() != admittedProjectId
                || (projectId != null && projectId != admittedProjectId)
                || note == null
                || note.id() == null
                || note.id() <= 0
                || note.projectId() == null
                || note.projectId() != admittedProjectId
                || note.noteableId() == null
                || note.noteableId() <= 0) return false;
        return switch (note.noteableType()) {
            case "Issue" ->
                issue != null
                        && mergeRequest == null
                        && !isDiffNote()
                        && issue.iid() != null
                        && issue.iid() > 0
                        && note.noteableId().equals(issue.id())
                        && note.projectId().equals(issue.projectId());
            case "MergeRequest" ->
                mergeRequest != null
                        && issue == null
                        && mergeRequest.iid() != null
                        && mergeRequest.iid() > 0
                        && note.noteableId().equals(mergeRequest.id())
                        && note.projectId().equals(mergeRequest.targetProjectId());
            case null, default -> false;
        };
    }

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
