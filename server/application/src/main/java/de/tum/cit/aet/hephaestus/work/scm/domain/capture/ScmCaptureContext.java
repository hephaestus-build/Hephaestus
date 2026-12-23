package de.tum.cit.aet.hephaestus.work.scm.domain.capture;

import de.tum.cit.aet.hephaestus.work.evidence.capture.CaptureRequest;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.spi.ItemSnapshot;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * @param occasion what an event review's occasion retained; null when the capture reads the current work
 * @param leftOut the mirror ids of the people whose own words the capture leaves out
 */
public record ScmCaptureContext(
        ItemSnapshot pinned,
        CaptureRequest request,
        ScmCapturedWork work,
        ScmCapturePreparation preparation,
        Instant capturedAt,
        @Nullable ScmCapturedOccasion occasion,
        Set<Long> leftOut) {
    public static final String OUTPUT_PREFIX = "context/";

    public ScmCaptureContext(
            ItemSnapshot pinned,
            CaptureRequest request,
            ScmCapturedWork work,
            ScmCapturePreparation preparation,
            Instant capturedAt) {
        this(pinned, request, work, preparation, capturedAt, null, Set.of());
    }

    public ScmCaptureContext(
            ItemSnapshot pinned,
            CaptureRequest request,
            ScmCapturedWork work,
            ScmCapturePreparation preparation,
            Instant capturedAt,
            @Nullable ScmCapturedOccasion occasion) {
        this(pinned, request, work, preparation, capturedAt, occasion, Set.of());
    }

    /** Whether the capture leaves out what this person wrote. */
    public boolean leftOut(@Nullable User author) {
        Long id = author == null ? null : author.getId();
        return id != null && leftOut.contains(id);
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
