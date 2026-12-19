package de.tum.cit.aet.hephaestus.integration.scm.domain.capture;

import de.tum.cit.aet.hephaestus.integration.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.integration.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.integration.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.work.evidence.capture.CaptureRequest;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.ItemSnapshot;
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
        var integration = pinned.integration();
        return ScmDiscussionSource.limitation(
                integration == null ? null : integration.kind(),
                pull.getDiscussionReadWhole(),
                pull.getDiscussionUnstoredNotes());
    }

    @Nullable
    String discussionLimitation(Issue issue, @Nullable String gap) {
        var integration = pinned.integration();
        var reason = ScmDiscussionSource.limitation(
                integration == null ? null : integration.kind(), gap == null, issue.getDiscussionUnstoredNotes());
        return gap != null && ScmCapturedWork.DISCUSSION_NOT_READ_WHOLE.equals(reason) ? gap : reason;
    }

    public boolean pullRequest() {
        return pinned.item().kind().equals(ScmItemEvents.PULL_REQUEST)
                || pinned.item().kind().equals(ScmItemEvents.PULL_REQUEST_REVIEW);
    }
}
