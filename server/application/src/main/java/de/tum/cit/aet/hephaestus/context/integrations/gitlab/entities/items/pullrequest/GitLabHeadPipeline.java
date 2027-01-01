package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.pullrequest;

import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderReply;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.pullrequest.HeadPipelineDetails;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.EvidenceReader;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.GitLabCalls;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.mergerequest.MergeRequest;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Locale;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.springframework.web.reactive.function.client.WebClientResponseException;

/**
 * What one read of a merge request showed about its head pipeline. GitLab answering that the head has no pipeline is
 * an observation; a read that failed, or that left the field or its status or SHA out, is not, and records nothing.
 *
 * @param status GitLab's {@code PipelineStatusEnum} name, for {@link Kind#REPORTED} only
 * @param sha the commit the reported pipeline ran for, for {@link Kind#REPORTED} only; it can be an earlier commit
 */
public record GitLabHeadPipeline(
        Kind kind,
        @Nullable String status,
        @Nullable String sha,
        @Nullable HeadPipelineDetails details) {

    public enum Kind {
        /** GitLab answered {@code headPipeline: null}: the head has no pipeline. */
        NO_PIPELINE,
        /** GitLab reported a pipeline with its status and SHA. */
        REPORTED,
        /** The read did not capture the head pipeline. */
        NOT_CAPTURED,
    }

    public static final GitLabHeadPipeline NO_PIPELINE = new GitLabHeadPipeline(Kind.NO_PIPELINE, null, null, null);
    public static final GitLabHeadPipeline NOT_CAPTURED = new GitLabHeadPipeline(Kind.NOT_CAPTURED, null, null, null);

    /** A delayed hook cannot supply current jobs. GitLab has to select the same run around the read. */
    public static @Nullable GitLabHeadPipeline current(
            GitLabCalls.Access access,
            String projectPath,
            long mergeRequest,
            int iid,
            GitLabMergeRequestHead.Pipeline pipeline) {
        HeadPipelineDetails snapshot = null;
        try {
            var jobs = GitLabMergeRequestFacts.readJobs(access, pipeline, false);
            if (jobs.isPresent() && projectPath.length() <= 480 && projectPath.matches("[a-zA-Z0-9._/-]+")) {
                String prefix = "/" + projectPath + "/-/";
                snapshot = new HeadPipelineDetails(
                        pipeline.sha(),
                        prefix + "pipelines/" + pipeline.id(),
                        jobs.get().jobs().stream()
                                .map(job -> new HeadPipelineDetails.Job(
                                        job.id(),
                                        EvidenceReader.plain(job.name()),
                                        EvidenceReader.plain(job.stage()),
                                        job.status().toUpperCase(Locale.ROOT),
                                        job.startedAt(),
                                        job.finishedAt(),
                                        prefix + "jobs/" + job.id()))
                                .toList(),
                        !jobs.get().truncated(),
                        GitLabTestReport.read(access, pipeline));
            }
        } catch (WebClientResponseException hidden) {
            // Access to the merge request does not guarantee access to CI jobs.
            var reply = ProviderReply.classify(ProviderReply.signalOf(hidden), Instant.now());
            if (!(reply instanceof ProviderReply.Forbidden || reply instanceof ProviderReply.NotFound)) throw hidden;
        }
        if (GitLabMergeRequestHead.read(access, pipeline.projectId(), mergeRequest, iid)
                .flatMap(head -> head.pipelineFor(pipeline.sha()))
                .filter(pipeline::equals)
                .isEmpty()) return null;
        return new GitLabHeadPipeline(Kind.REPORTED, pipeline.status(), pipeline.sha(), snapshot);
    }

    public static GitLabHeadPipeline reported(String status, String sha) {
        return new GitLabHeadPipeline(Kind.REPORTED, status, sha, null);
    }

    /**
     * Records this observation on {@code mergeRequest}, read from GitLab by a request made at {@code requestedAt}: a
     * reported pipeline under the commit that it ran for, no pipeline under the head that it was read for. An
     * observation stored since the request began stands.
     *
     * @return whether anything changed
     */
    public boolean observeOn(MergeRequest mergeRequest, Instant requestedAt) {
        String head = mergeRequest.getHeadSha();
        if (mergeRequest.isAuthoredTextErased()
                || kind == Kind.NOT_CAPTURED
                || (kind == Kind.NO_PIPELINE && head == null)) return false;
        Instant latest = mergeRequest.getHeadPipelineObservedAt();
        if (latest != null && requestedAt.truncatedTo(ChronoUnit.MICROS).isBefore(latest)) return false;
        boolean changed = kind == Kind.REPORTED
                ? mergeRequest.observeHeadPipeline(
                        Objects.requireNonNull(sha), word(Objects.requireNonNull(status)), requestedAt)
                : mergeRequest.observeHeadPipeline(Objects.requireNonNull(head), null, requestedAt);
        var current = details != null && details.sha().equals(head) ? details : null;
        if (Objects.equals(mergeRequest.getHeadPipeline(), current)) return changed;
        mergeRequest.setHeadPipeline(current);
        return true;
    }

    /** GitLab's word for the status, in lower case. A pipeline that GitLab still cancels reads as canceled. */
    static String word(String status) {
        String word = status.toLowerCase(Locale.ROOT);
        return "canceling".equals(word) ? "canceled" : word;
    }
}
