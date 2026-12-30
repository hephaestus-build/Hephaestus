package de.tum.cit.aet.hephaestus.work.integrations.gitlab.pullrequest;

import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.GitLabUserLookup;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.HeadPipelineDetails;
import de.tum.cit.aet.hephaestus.work.spi.EvidenceReader;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;
import org.springframework.graphql.client.ClientGraphQlResponse;

/**
 * Reads the merge request fields that merge advice depends on, telling a value GitLab stated apart from one it failed
 * to give. GitLab answers a field it could not resolve with {@code null} and an error at that field's path, so a
 * {@code null} alone is not an answer: each read asks Spring for the errors at, above or below the exact field path
 * ({@link org.springframework.graphql.ResponseField#getErrors()}). A page read names the merge request by its index,
 * {@code project.mergeRequests.nodes[i]}, so one merge request's error leaves the others' fields alone.
 */
final class GitLabMergeRequestFields {

    private GitLabMergeRequestFields() {}

    /** Whether the response carries an error for {@code path}, or for a field above or below it. */
    static boolean failed(ClientGraphQlResponse response, String path) {
        return !response.field(path).getErrors().isEmpty();
    }

    /** A provider count, or unknown where its own field or an ancestor failed to load. */
    static @Nullable Integer count(
            ClientGraphQlResponse response, String parentPath, Map<String, Object> fields, String name) {
        if (failed(response, parentPath + "." + name)) {
            return null;
        }
        return fields.get(name) instanceof Number count ? count.intValue() : null;
    }

    /**
     * The head pipeline of the merge request at {@code mergeRequestPath}: no pipeline only where GitLab returned the
     * field, as {@code null}, with no error; a pipeline only with its status and SHA and no error at or below it.
     */
    static GitLabHeadPipeline headPipeline(
            ClientGraphQlResponse response, String mergeRequestPath, Map<String, Object> mergeRequest) {
        String path = mergeRequestPath + ".headPipeline";
        if (!mergeRequest.containsKey("headPipeline") || failed(response, path)) {
            return GitLabHeadPipeline.NOT_CAPTURED;
        }
        Object pipeline = mergeRequest.get("headPipeline");
        if (pipeline == null) {
            return GitLabHeadPipeline.NO_PIPELINE;
        }
        if (pipeline instanceof Map<?, ?> fields
                && fields.get("status") instanceof String status
                && fields.get("sha") instanceof String sha
                && !sha.isBlank()) {
            var details = mergeRequest.get("workPipeline") instanceof Map<?, ?> shown
                            && !failed(response, mergeRequestPath + ".workPipeline")
                            && status.equals(shown.get("status"))
                            && sha.equals(shown.get("sha"))
                    ? jobs(shown, sha)
                    : null;
            // The same commit can have several pipelines. Match the selected run on all three reads.
            if (details != null
                    && sha.equals(mergeRequest.get("diffHeadSha"))
                    && sha.matches("[0-9a-f]{40}|[0-9a-f]{64}")
                    && !failed(response, mergeRequestPath + ".diffHeadSha")
                    && details.path().equals(fields.get("path"))
                    && mergeRequest.get("testPipeline") instanceof Map<?, ?> tests
                    && !failed(response, mergeRequestPath + ".testPipeline")
                    && details.path().equals(tests.get("path"))
                    && status.equals(tests.get("status"))
                    && sha.equals(tests.get("sha"))) {
                details = new HeadPipelineDetails(
                        sha, details.path(), details.jobs(), details.complete(), GitLabTestReport.summary(tests));
            }
            return new GitLabHeadPipeline(GitLabHeadPipeline.Kind.REPORTED, status, sha, details);
        }
        return GitLabHeadPipeline.NOT_CAPTURED;
    }

    /** One page of jobs. It is complete only if it is the last page and each of its jobs is readable. */
    static @Nullable HeadPipelineDetails jobs(Map<?, ?> pipeline, String sha) {
        if (!(pipeline.get("path") instanceof String path)
                || path.length() > 512
                || !path.matches("/[a-zA-Z0-9._/-]+/-/pipelines/[1-9][0-9]*")
                || !(pipeline.get("jobs") instanceof Map<?, ?> jobs)
                || !(jobs.get("nodes") instanceof List<?> rows)
                || rows.size() > 100) return null;
        String prefix = path.substring(0, path.lastIndexOf("/pipelines/")) + "/jobs/";
        var values = new ArrayList<HeadPipelineDetails.Job>();
        boolean complete =
                jobs.get("pageInfo") instanceof Map<?, ?> info && Boolean.FALSE.equals(info.get("hasNextPage"));
        for (var row : rows) {
            if (!(row instanceof Map<?, ?> job)
                    || !(job.get("name") instanceof String name)
                    || name.isBlank()
                    || name.length() > 200
                    || !(job.get("status") instanceof String status)
                    || !status.matches("[A-Z_]{1,48}")
                    || !(job.get("webPath") instanceof String jobPath)
                    || !jobPath.startsWith(prefix)
                    || !jobPath.substring(prefix.length()).matches("[1-9][0-9]{0,18}")) {
                complete = false;
                continue;
            }
            var stage = job.get("stage") instanceof Map<?, ?> grouping
                            && grouping.get("name") instanceof String label
                            && label.length() <= 200
                    ? EvidenceReader.plain(label)
                    : null;
            values.add(new HeadPipelineDetails.Job(
                    EvidenceReader.plain(name),
                    stage,
                    status,
                    time(job.get("startedAt")),
                    time(job.get("finishedAt")),
                    jobPath));
        }
        return new HeadPipelineDetails(sha, path, values, complete, null);
    }

    private static @Nullable Instant time(@Nullable Object value) {
        if (!(value instanceof String text) || text.length() > 64) return null;
        try {
            return Instant.parse(text);
        } catch (DateTimeParseException invalid) {
            return null;
        }
    }

    /**
     * The diff version of the merge request at {@code mergeRequestPath} for {@code head}, its {@code diffHeadSha} read
     * on its own: only where GitLab gave both shas without an error and paired them with that head. Otherwise
     * {@code null}, never the base beside another or an unknown head.
     */
    static GitLabMergeRequestReadinessReader.@Nullable DiffRefs diffRefs(
            ClientGraphQlResponse response,
            String mergeRequestPath,
            Map<String, Object> mergeRequest,
            @Nullable String head) {
        String path = mergeRequestPath + ".diffRefs";
        if (head == null
                || head.isBlank()
                || failed(response, mergeRequestPath + ".diffHeadSha")
                || failed(response, path)
                || failed(response, path + ".headSha")
                || failed(response, path + ".baseSha")
                || !(mergeRequest.get("diffRefs") instanceof Map<?, ?> refs)
                || !(refs.get("headSha") instanceof String pairedHead)
                || !head.equals(pairedHead)
                || !(refs.get("baseSha") instanceof String base)
                || base.isBlank()) return null;
        String targetBranch = failed(response, mergeRequestPath + ".targetBranch")
                ? null
                : mergeRequest.get("targetBranch") instanceof String target ? target : null;
        return new GitLabMergeRequestReadinessReader.DiffRefs(pairedHead, base, targetBranch);
    }

    /** GitLab's {@code approved}, or {@code null} where it did not give one: a failed read is not a refusal. */
    static @Nullable Boolean approved(
            ClientGraphQlResponse response, String mergeRequestPath, Map<String, Object> mergeRequest) {
        if (failed(response, mergeRequestPath + ".approved")) {
            return null;
        }
        return mergeRequest.get("approved") instanceof Boolean approved ? approved : null;
    }

    /**
     * The nodes of the connection {@code name} of the merge request at {@code mergeRequestPath}, or {@code null} where
     * GitLab failed to give them: an error at or below the connection, or no list of nodes. It says nothing about
     * further pages; see {@link #overflows}.
     */
    @SuppressWarnings("unchecked")
    static @Nullable List<Map<String, Object>> nodes(
            ClientGraphQlResponse response, String mergeRequestPath, Map<String, Object> mergeRequest, String name) {
        if (failed(response, mergeRequestPath + "." + name)
                || !(mergeRequest.get(name) instanceof Map<?, ?> connection)
                || !(connection.get("nodes") instanceof List<?> nodes)) {
            return null;
        }
        return (List<Map<String, Object>>) nodes;
    }

    /** Whether the connection {@code name} holds more than the page read: GitLab counts more, or says more follows. */
    static boolean overflows(Map<String, Object> mergeRequest, String name, int read) {
        if (!(mergeRequest.get(name) instanceof Map<?, ?> connection)) {
            return false;
        }
        boolean more = connection.get("pageInfo") instanceof Map<?, ?> pageInfo
                && Boolean.TRUE.equals(pageInfo.get("hasNextPage"));
        return more || (connection.get("count") instanceof Number count && count.intValue() > read);
    }

    /**
     * The whole connection {@code name} as read in one page, each node mapped; {@code null} where it failed or holds
     * more than one page.
     */
    static <T> @Nullable List<T> wholePage(
            ClientGraphQlResponse response,
            String mergeRequestPath,
            Map<String, Object> mergeRequest,
            String name,
            Function<Map<String, Object>, T> mapping) {
        List<Map<String, Object>> nodes = nodes(response, mergeRequestPath, mergeRequest, name);
        if (nodes == null || overflows(mergeRequest, name, nodes.size())) {
            return null;
        }
        List<T> mapped = new ArrayList<>(nodes.size());
        for (Map<String, Object> node : nodes) {
            mapped.add(mapping.apply(node));
        }
        return mapped;
    }

    /** Reads a {@link GitLabMergeRequestProcessor.SyncUserData} from a user node. */
    static GitLabMergeRequestProcessor.SyncUserData user(Map<String, Object> userMap) {
        return new GitLabMergeRequestProcessor.SyncUserData(
                (String) userMap.get("id"),
                (String) userMap.get("username"),
                (String) userMap.get("name"),
                (String) userMap.get("avatarUrl"),
                (String) userMap.get("webUrl"),
                (String) userMap.get("publicEmail"),
                GitLabUserLookup.botOf(userMap));
    }

    /**
     * Reads a reviewer node with GitLab's state for them. {@code mergeRequestInteraction} is null for a reviewer
     * who can no longer access the merge request.
     *
     * @see <a href="https://docs.gitlab.com/api/graphql/reference/#usermergerequestinteraction">GitLab
     *     UserMergeRequestInteraction</a>
     */
    @SuppressWarnings("unchecked")
    static GitLabMergeRequestProcessor.SyncReviewerData reviewer(Map<String, Object> reviewerMap) {
        Map<String, Object> interaction = (Map<String, Object>) reviewerMap.get("mergeRequestInteraction");
        return new GitLabMergeRequestProcessor.SyncReviewerData(
                user(reviewerMap), interaction == null ? null : (String) interaction.get("reviewState"));
    }
}
