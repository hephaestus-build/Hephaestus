package de.tum.cit.aet.hephaestus.work.integrations.gitlab.pullrequest;

import de.tum.cit.aet.hephaestus.connections.integrations.ProviderReply;
import de.tum.cit.aet.hephaestus.connections.integrations.gitlab.GitLabCalls;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.CheckState;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.HeadPipelineDetails;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.work.spi.EvidenceReader;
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
     * Records this observation as the provider's rollup for {@code pr}, read from GitLab by a request made at
     * {@code requestedAt}: a reported pipeline under the SHA it ran for, no pipeline under the head it was read for. An
     * observation stored since the request began stands ({@link PullRequest#observeHeadChecks(String, CheckState,
     * boolean, Instant)}).
     *
     * @return whether anything changed
     */
    public boolean observeOn(PullRequest pr, Instant requestedAt) {
        if (pr.isAuthoredTextErased()
                || kind == Kind.NOT_CAPTURED
                || (kind == Kind.NO_PIPELINE && pr.getHeadRefOid() == null)) return false;
        Instant latest = pr.getHeadCheckObservedAt();
        if (latest != null && requestedAt.truncatedTo(ChronoUnit.MICROS).isBefore(latest)) return false;
        boolean changed = switch (kind) {
            case REPORTED ->
                pr.observeHeadChecks(
                        Objects.requireNonNull(sha),
                        mapPipelineStatus(Objects.requireNonNull(status)),
                        true,
                        requestedAt);
            case NO_PIPELINE -> {
                String head = pr.getHeadRefOid();
                yield head != null && pr.observeHeadChecks(head, CheckState.NO_PIPELINE, true, requestedAt);
            }
            case NOT_CAPTURED -> false;
        };
        var current = details != null && details.sha().equals(pr.getHeadRefOid()) ? details : null;
        if (Objects.equals(pr.getHeadPipelineDetails(), current)) return changed;
        pr.setHeadPipelineDetails(current);
        return true;
    }

    /**
     * The status of a pipeline GitLab reported as one {@link CheckState}: a pipeline that has not finished is pending
     * whatever stage it is in. A head with no pipeline has no status to map: {@link Kind} tells it apart from a pipeline
     * that was not read.
     */
    public static CheckState mapPipelineStatus(String status) {
        return switch (status.toUpperCase(Locale.ROOT)) {
            case "SUCCESS" -> CheckState.SUCCESS;
            case "FAILED" -> CheckState.FAILURE;
            case "CANCELED", "CANCELING" -> CheckState.CANCELLED;
            case "SKIPPED" -> CheckState.SKIPPED;
            default -> CheckState.PENDING;
        };
    }
}
