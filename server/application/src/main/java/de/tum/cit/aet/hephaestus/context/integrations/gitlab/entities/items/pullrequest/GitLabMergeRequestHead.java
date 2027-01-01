package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.pullrequest;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.GitLabCalls;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/** GitLab selects the head pipeline. A pipeline hook can name an older run on the same commit. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record GitLabMergeRequestHead(
        long id,
        int iid,
        @JsonProperty("project_id") long projectId,
        @Nullable String sha,
        @JsonProperty("head_pipeline") @Nullable Pipeline headPipeline,
        @JsonProperty("diff_refs") @Nullable Refs diffRefs,
        @JsonProperty("detailed_merge_status") @Nullable String detailedMergeStatus) {

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Refs(
            @JsonProperty("base_sha") String base,
            @JsonProperty("start_sha") String start,
            @JsonProperty("head_sha") String head) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Pipeline(
            long id,
            @JsonProperty("project_id") long projectId,
            String sha,
            String status,
            @Nullable String ref,
            @JsonProperty("updated_at") @Nullable Instant updatedAt) {}

    public static Optional<GitLabMergeRequestHead> read(
            GitLabCalls.Access access, long project, long mergeRequest, int number) {
        var head = access.read(
                        Duration.ofSeconds(10),
                        GitLabMergeRequestHead.class,
                        "/projects/{project}/merge_requests/{iid}",
                        project,
                        number)
                .getBody();
        if (head == null || head.projectId != project || head.id != mergeRequest || head.iid != number)
            return Optional.empty();
        return Optional.of(head);
    }

    public Optional<Pipeline> pipelineFor(String commit) {
        return Optional.ofNullable(headPipeline)
                .filter(pipeline -> pipeline.id() > 0
                        && pipeline.projectId() == projectId
                        && commit.matches("[0-9a-f]{40}|[0-9a-f]{64}")
                        && commit.equals(sha)
                        && commit.equals(pipeline.sha())
                        && pipeline.status() != null
                        && pipeline.status().matches("[a-z_]{1,64}"));
    }
}
