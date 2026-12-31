package de.tum.cit.aet.hephaestus.work.integrations.gitlab.mergerequest;

import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.CheckState;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.ReviewDecision;
import java.util.Locale;
import org.jspecify.annotations.Nullable;

/** The words that every tool shares, made from what GitLab says about a merge request. */
public final class GitLabGeneralWords {
    private GitLabGeneralWords() {}

    /**
     * The state of the head pipeline. A pipeline that has not finished is pending, whatever stage it is in.
     *
     * @param sha the commit of which GitLab said something, null when it said nothing
     * @param status GitLab's word, null when the commit has no pipeline
     */
    public static @Nullable CheckState checks(@Nullable String sha, @Nullable String status) {
        if (sha == null) return null;
        if (status == null) return CheckState.NO_PIPELINE;
        return switch (status.toLowerCase(Locale.ROOT)) {
            case "success" -> CheckState.SUCCESS;
            case "failed" -> CheckState.FAILURE;
            case "canceled", "canceling" -> CheckState.CANCELLED;
            case "skipped" -> CheckState.SKIPPED;
            default -> CheckState.PENDING;
        };
    }

    /** Whether the merge request can be merged now, from {@code detailed_merge_status}. */
    public static @Nullable String mergeState(@Nullable String detailedMergeStatus) {
        if (detailedMergeStatus == null) return null;
        return switch (detailedMergeStatus) {
            case "mergeable" -> "CLEAN";
            case "broken_status", "ci_must_pass", "ci_still_running" -> "UNSTABLE";
            case "conflict", "need_rebase" -> "DIRTY";
            case "not_approved", "blocked_status", "policies_denied", "requested_changes" -> "BLOCKED";
            case "not_open" -> "BEHIND";
            default -> "UNKNOWN";
        };
    }

    /** Whether GitLab would merge now; null while GitLab still works it out or did not say it. */
    public static @Nullable Boolean mergeable(@Nullable String detailedMergeStatus) {
        if (detailedMergeStatus == null) return null;
        return switch (detailedMergeStatus) {
            case "checking", "approvals_syncing", "unchecked", "preparing" -> null;
            default -> "mergeable".equals(detailedMergeStatus);
        };
    }

    /**
     * A standing request for changes decides, over any approval. Without one the merge request is approved only when
     * somebody approved it and GitLab says that the approval rules are met: GitLab says that also of a project that
     * requires no approval, when nobody gave one.
     *
     * @param approved GitLab's answer, null while GitLab works it out or did not say it
     */
    public static @Nullable ReviewDecision reviewDecision(
            @Nullable String detailedMergeStatus,
            boolean reviewerRequestedChanges,
            @Nullable Boolean approved,
            boolean standingApproval) {
        if ("checking".equals(detailedMergeStatus) || "approvals_syncing".equals(detailedMergeStatus)) return null;
        if (reviewerRequestedChanges || "requested_changes".equals(detailedMergeStatus))
            return ReviewDecision.CHANGES_REQUESTED;
        if (approved == null) return null;
        return approved && standingApproval ? ReviewDecision.APPROVED : ReviewDecision.REVIEW_REQUIRED;
    }
}
