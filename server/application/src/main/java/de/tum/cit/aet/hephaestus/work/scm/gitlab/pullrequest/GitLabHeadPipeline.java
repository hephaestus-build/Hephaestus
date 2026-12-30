package de.tum.cit.aet.hephaestus.work.scm.gitlab.pullrequest;

import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.CheckState;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.HeadPipelineDetails;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequest;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Locale;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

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
        if (kind == Kind.NOT_CAPTURED || (kind == Kind.NO_PIPELINE && pr.getHeadRefOid() == null)) return false;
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
        if (Objects.equals(pr.getHeadPipelineDetails(), details)) return changed;
        pr.setHeadPipelineDetails(details);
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
