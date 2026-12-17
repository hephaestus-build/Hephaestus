package de.tum.cit.aet.hephaestus.integration.scm.domain.capture;

import de.tum.cit.aet.hephaestus.evidence.capture.CaptureRequest;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.integration.core.spi.ItemSnapshot;
import de.tum.cit.aet.hephaestus.integration.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.integration.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.integration.scm.domain.pullrequest.PullRequest;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** @param occasion what an event review's occasion retained; null when the capture reads the current work */
public record ScmCaptureContext(
        ItemSnapshot pinned,
        CaptureRequest request,
        ScmCapturedWork work,
        ScmCapturePreparation preparation,
        Instant capturedAt,
        @Nullable ScmCapturedOccasion occasion) {
    public static final String OUTPUT_PREFIX = "context/";

    public ScmCaptureContext(
            ItemSnapshot pinned,
            CaptureRequest request,
            ScmCapturedWork work,
            ScmCapturePreparation preparation,
            Instant capturedAt) {
        this(pinned, request, work, preparation, capturedAt, null);
    }

    public long workspaceId() {
        return pinned.item().workspaceId();
    }

    public UUID jobId() {
        return request.jobId();
    }

    @Nullable
    String discussionLimitation(PullRequest pull) {
        return discussionLimitation(
                pull,
                Boolean.TRUE.equals(pull.getDiscussionReadWhole()) ? null : ScmCapturedWork.DISCUSSION_NOT_READ_WHOLE);
    }

    /** A complete mirror can still omit notes that feedback readers cannot see. */
    @Nullable
    String discussionLimitation(Issue issue, @Nullable String gap) {
        var integration = pinned.integration();
        if (integration != null && integration.kind() == IntegrationKind.GITHUB) return gap;
        var internal = issue.getDiscussionHoldsInternalNote();
        if (Boolean.TRUE.equals(internal)) return ScmCapturedWork.INTERNAL_NOTE;
        return internal == null && gap == null ? ScmCapturedWork.DISCUSSION_NOT_READ_WHOLE : gap;
    }

    public boolean pullRequest() {
        return pinned.item().kind().equals(ScmItemEvents.PULL_REQUEST)
                || pinned.item().kind().equals(ScmItemEvents.PULL_REQUEST_REVIEW);
    }
}
