package de.tum.cit.aet.hephaestus.work.integrations.gitlab.pullrequest;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.GitLabSyncConstants;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.GitLabUserLookup;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.ProcessingContext;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.events.GitLabPayloads;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.mergerequest.Approval;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.mergerequest.ApprovalRepository;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.mergerequest.MergeRequest;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.mergerequest.MergeRequestRepository;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.mergerequest.Reviewer;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.mergerequest.ReviewerRepository;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.project.Project;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.pullrequest.GitLabMergeRequestProcessor.SyncReviewerData;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.user.GitLabUserService;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.PostgresStringUtils;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreview.PullRequestReview;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.scm.events.ScmDomainEvent;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Records what GitLab says about merging a stored merge request: its reviewers and approvals, GitLab's answer whether
 * the required approvals are there, its merge status, and the facts of a completed merge. An approval is one row for
 * each merge request and person. It is reported as a submitted review when it is given, and as a dismissed one when
 * its author takes it back.
 */
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true", matchIfMissing = false)
public class GitLabMergeRequestReadiness {
    private static final Logger log = LoggerFactory.getLogger(GitLabMergeRequestReadiness.class);

    private final MergeRequestRepository mergeRequests;
    private final ApprovalRepository approvals;
    private final ReviewerRepository reviewers;
    private final GitLabUserService gitLabUserService;
    private final ApplicationEventPublisher eventPublisher;
    private final Removals removals;
    private final ItemIndexService items;

    /**
     * Records what GitLab said about merging merge request {@code iid}, read after a webhook with the read begun at
     * {@code requestedAt}, where it still describes what is stored. Runs after the read, in its own transaction, with
     * the merge request's row locked; the caller checks first that the delivery may still write.
     *
     * <p>Mutable readiness is recorded only when GitLab names this repository's project and this merge request, both
     * open or both merged, at the head stored now, and not at an older version: a push stored meanwhile is
     * read again after its own event, and the answer never moves the head. The head pipeline is recorded as observed
     * ({@link GitLabHeadPipeline}) under its own clock. The reviewers, approvals, GitLab's answer on the approvals and its
     * merge status are recorded together, only when no webhook or read received after
     * {@code requestedAt} is stored ({@link MergeRequest#takesReviewSnapshotAt}); mergeability and approvals stay unknown
     * while GitLab is still settling them ({@link #isSettling}), and the approvals come only from a whole list.
     * An older GraphQL version can date already-standing merged approvals only through
     * {@link #recoverStandingApprovalDates}, without changing mutable readiness or membership. A read at the webhook
     * version's second can also fill a missing diff base for the same head and target.
     *
     * @return whether the facts were recorded
     */
    @Transactional
    public boolean applyReadiness(
            Project project,
            int iid,
            GitLabMergeRequestReadinessReader.Facts facts,
            Instant requestedAt,
            ProcessingContext context) {
        MergeRequest mergeRequest = mergeRequests.lock(project.getId(), iid).orElse(null);
        if (mergeRequest == null) return false;
        boolean merged = mergeRequest.isMerged();
        String reason = readinessMismatch(project, mergeRequest, facts, merged);
        ProcessingContext read = context.withObservedAt(requestedAt);
        if (reason != null) {
            log.debug("Skipped merge request readiness: mergeRequestId={}, reason={}", mergeRequest.getId(), reason);
            if (!"olderVersion".equals(reason)) return false;
            boolean filled = fillMissingDiffBase(
                    mergeRequest,
                    facts.mergeRequestNativeId(),
                    facts.state(),
                    facts.updatedAt(),
                    facts.diffRefs(),
                    read);
            boolean dated = !isSettling(facts.detailedMergeStatus())
                    && recoverStandingApprovalDates(
                            mergeRequest, facts.headSha(), facts.approvers(), facts.approvalRows(), requestedAt);
            if (filled || dated) refresh(mergeRequest);
            return filled || dated;
        }
        boolean settling = isSettling(facts.detailedMergeStatus());
        facts.headPipeline().observeOn(mergeRequest, requestedAt);
        if (!mergeRequest.takesReviewSnapshotAt(requestedAt)) {
            log.debug("Kept reviews stored after the readiness read began: mergeRequestId={}", mergeRequest.getId());
            refresh(mergeRequest);
            return true;
        }
        // Accept diff refs only from a current read; an absent pair cannot replace the stored pair.
        var pair = facts.diffRefs();
        boolean basePaired = false;
        if (pair != null && pair.head().equals(mergeRequest.getHeadSha())) {
            basePaired = !pair.base().equals(mergeRequest.getBaseSha());
            mergeRequest.setBaseSha(pair.base());
        }
        updateSyncReviewers(facts.reviewers(), mergeRequest, read);
        recordReviewSnapshot(
                mergeRequest, settling ? null : facts.approved(), facts.approvers(), facts.detailedMergeStatus());
        if (!settling) reconcileApprovals(facts.approvers(), mergeRequest, read, facts.approvalRows());
        refresh(mergeRequest);
        if (basePaired) {
            // The change lets occasions recorded at this head pin their version.
            eventPublisher.publishEvent(new ScmDomainEvent.PullRequestUpdated(
                    GitLabPayloads.pullRequest(mergeRequest), Set.of("baseRefOid"), read.event()));
        }
        return true;
    }

    /** Fills the base of a pending occasion after the project admission check. */
    @Transactional
    public void completeDiffBase(
            Project project, int iid, GitLabMergeRequestReadinessReader.Facts facts, ProcessingContext context) {
        if (facts.projectNativeId() != project.getNativeId()) return;
        mergeRequests
                .lock(project.getId(), iid)
                .filter(mergeRequest -> fillMissingDiffBase(
                        mergeRequest,
                        facts.mergeRequestNativeId(),
                        facts.state(),
                        facts.updatedAt(),
                        facts.diffRefs(),
                        context))
                .ifPresent(this::refresh);
    }

    /**
     * Records a missing base while the read still describes the stored merge request. The caller holds its row.
     *
     * @param state GitLab's word for the state that the read saw
     */
    boolean fillMissingDiffBase(
            MergeRequest mergeRequest,
            long nativeId,
            @Nullable String state,
            Instant updatedAt,
            GitLabMergeRequestReadinessReader.@Nullable DiffRefs pair,
            ProcessingContext context) {
        if (pair == null || pair.targetBranch() == null) return false;
        var read = MergeRequest.State.of(state);
        if (mergeRequest.getBaseSha() != null
                || mergeRequest.getNativeId() != nativeId
                || (mergeRequest.getState() != read && !(mergeRequest.isOpen() && read.isOpen()))
                || !pair.head().equals(mergeRequest.getHeadSha())
                || !pair.targetBranch().equals(mergeRequest.getTargetBranch())) return false;
        // GitLab GraphQL gives only seconds. The diff can fill a hole on the mirror within that second.
        Instant versionThrough = updatedAt.equals(updatedAt.truncatedTo(ChronoUnit.SECONDS))
                ? updatedAt.plusSeconds(1).minusNanos(1)
                : updatedAt;
        Instant storedAt = mergeRequest.getUpdatedAt();
        if (storedAt != null && versionThrough.isBefore(storedAt)) return false;
        Instant lastWrite = mergeRequest.getLastSyncAt();
        if (lastWrite != null && context.observedAt().isBefore(lastWrite)) return false;
        mergeRequest.setBaseSha(pair.base());
        eventPublisher.publishEvent(new ScmDomainEvent.PullRequestUpdated(
                GitLabPayloads.pullRequest(mergeRequest), Set.of("baseRefOid"), context.event()));
        return true;
    }

    /**
     * The date of an approval on a merged merge request can be read at the exact version of GitLab's own answer, also
     * when GraphQL's seconds cannot order its other facts against a webhook's milliseconds. Only approvals that stand
     * are dated. The exact version and words, the current head and the same set of people give no right to change who
     * approved. An answer without its own facts, or without a description, cannot take this path.
     */
    boolean recoverStandingApprovalDates(
            MergeRequest mergeRequest,
            @Nullable String head,
            @Nullable List<GitLabUserLookup> approvers,
            GitLabApprovalClient.@Nullable Snapshot rows,
            Instant requestedAt) {
        Project project = mergeRequest.getProject();
        if (!mergeRequest.isMerged()
                || approvers == null
                || rows == null
                || rows.id() == null
                || !Objects.equals(rows.id(), mergeRequest.getNativeId())
                || rows.iid() == null
                || rows.iid() != mergeRequest.getIid()
                || rows.projectId() == null
                || !Objects.equals(rows.projectId(), project.getNativeId())
                || !"merged".equalsIgnoreCase(rows.state())
                || head == null
                || !head.equals(mergeRequest.getHeadSha())
                || rows.updatedAt() == null
                || !rows.updatedAt().equals(mergeRequest.getUpdatedAt())
                || rows.title() == null
                || !Objects.equals(PostgresStringUtils.sanitize(rows.title()), mergeRequest.getTitle())
                || rows.description() == null
                || !Objects.equals(PostgresStringUtils.sanitize(rows.description()), mergeRequest.getDescription())) {
            return false;
        }
        var dates = rows.datesFor(project.getNativeId(), mergeRequest.getNativeId(), mergeRequest.getIid(), approvers);
        if (dates == null) return false;
        long providerId = project.getProviderId();
        // Only after the whole answer is verified: an erased approver, or one whose erasure runs, is left out on both
        // sides. Their row is no proof and is never dated (#6209).
        Map<Long, Approval> standing = new HashMap<>();
        for (Approval approval : approvals.findByMergeRequest_Id(mergeRequest.getId())) {
            if (approval.getWithdrawnAt() != null) continue;
            User user = approval.getUser();
            long userId = user.getNativeId();
            if (erased(providerId, userId)) continue;
            if (!Objects.equals(providerId, user.getProviderId()) || standing.put(userId, approval) != null)
                return false;
        }
        Set<Long> expected = new HashSet<>();
        for (var approver : approvers) {
            // datesFor already validated each global identity.
            long approverId = GitLabSyncConstants.extractNumericId(Objects.requireNonNull(approver.globalId()));
            if (!erased(providerId, approverId)) expected.add(approverId);
        }
        if (!standing.keySet().equals(expected) || !mergeRequest.takesReviewSnapshotAt(requestedAt)) return false;
        standing.forEach((userId, approval) -> approval.setApprovedAt(dates.get(userId)));
        return true;
    }

    /** Whether the GitLab user {@code nativeId} is erased, or being erased: Hephaestus reads none of their reviews. */
    private boolean erased(long providerId, long nativeId) {
        return removals.isRemoved(providerId, Long.toString(nativeId), null);
    }

    /** Why GitLab's answer does not describe the stored merge request, or {@code null} when it does. */
    private static @Nullable String readinessMismatch(
            Project project, MergeRequest mergeRequest, GitLabMergeRequestReadinessReader.Facts facts, boolean merged) {
        if (facts.projectNativeId() != project.getNativeId()) return "otherProject";
        if (facts.mergeRequestNativeId() != mergeRequest.getNativeId()) return "otherMergeRequest";
        var read = MergeRequest.State.of(facts.state());
        if (merged ? read != MergeRequest.State.MERGED : !(mergeRequest.isOpen() && read.isOpen()))
            return merged ? "notMerged" : "notOpen";
        if (!facts.headSha().equals(mergeRequest.getHeadSha())) return "otherHead";
        if (mergeRequest.getUpdatedAt() != null && facts.updatedAt().isBefore(mergeRequest.getUpdatedAt()))
            return "olderVersion";
        return null;
    }

    /**
     * Why GitLab's report of a merge is not about the merge of {@code mergeRequest}, or {@code null} when it is: this merge
     * request, merged in GitLab and as stored, at the stored head, with the stored merge commit where both know one.
     * No version is compared. A merged merge request's title or description can still change, but who merged it, when
     * and into which commit are facts of the completed merge that do not; so they hold whatever version GitLab dated
     * its report with. GitLab's GraphQL dates to the second what its webhooks date to the millisecond, so the report
     * of a merge is dated before the merge webhook it follows.
     */
    static @Nullable String mergeMismatch(
            MergeRequest mergeRequest,
            long mergeRequestNativeId,
            @Nullable String state,
            @Nullable String head,
            @Nullable String commit) {
        if (mergeRequestNativeId != mergeRequest.getNativeId()) return "otherMergeRequest";
        if (!mergeRequest.isMerged() || MergeRequest.State.of(state) != MergeRequest.State.MERGED) return "notMerged";
        if (head == null || !head.equals(mergeRequest.getHeadSha())) return "otherHead";
        if (commit != null
                && mergeRequest.getMergeCommitSha() != null
                && !commit.equals(mergeRequest.getMergeCommitSha())) return "otherMergeCommit";
        return null;
    }

    /**
     * Records what is unknown about the merge from GitLab's report of it, which {@link #mergeMismatch} accepted: a
     * merger, merge commit or merge time already stored stays, and one GitLab does not name stays unknown.
     *
     * @return whether anything was recorded
     */
    boolean fillUnknownMerge(
            MergeRequest mergeRequest,
            @Nullable GitLabUserLookup merger,
            @Nullable Instant mergedAt,
            @Nullable String commit) {
        long providerId = mergeRequest.getProviderId();
        boolean changed = false;
        if (mergeRequest.getMergeUser() == null && merger != null) {
            // An erased merger is linked to nothing again (#6188); the merge request keeps no merger.
            User user = gitLabUserService.isErased(merger, providerId)
                    ? null
                    : gitLabUserService.findOrCreateUser(merger, providerId);
            if (user != null) {
                mergeRequest.setMergeUser(user);
                changed = true;
            }
        }
        if (mergeRequest.getMergeCommitSha() == null && commit != null) {
            mergeRequest.setMergeCommitSha(commit);
            changed = true;
        }
        if (mergeRequest.getMergedAt() == null && mergedAt != null) {
            mergeRequest.setMergedAt(mergedAt);
            if (mergeRequest.getClosedAt() == null) mergeRequest.setClosedAt(mergedAt);
            changed = true;
        }
        if (changed) log.debug("Recorded merge facts from GitLab: mergeRequestId={}", mergeRequest.getId());
        return changed;
    }

    /**
     * Records who merged merge request {@code iid}, when, and the merge commit, read from GitLab after its merge webhook
     * where the webhook named none of them. Runs after the read, in its own transaction, with the merge request's row
     * locked; the caller checks first that the delivery may still write.
     *
     * <p>Nothing is recorded unless GitLab's answer is about this repository's project and the stored merge
     * ({@link #mergeMismatch}); its version is not compared. Only what is unknown is filled in, and only with what
     * GitLab named: a merger or commit already stored stays, and one GitLab does not name stays unknown.
     *
     * @return whether anything was recorded
     */
    @Transactional
    public boolean applyTerminalFacts(Project project, int iid, GitLabMergeRequestReadinessReader.Facts facts) {
        MergeRequest mergeRequest = mergeRequests.lock(project.getId(), iid).orElse(null);
        if (mergeRequest == null) return false;
        GitLabMergeRequestReadinessReader.Merge merge = facts.merge();
        String reason = facts.projectNativeId() != project.getNativeId()
                ? "otherProject"
                : mergeMismatch(
                        mergeRequest, facts.mergeRequestNativeId(), facts.state(), facts.headSha(), merge.commitSha());
        if (reason != null) {
            log.debug("Skipped merge facts: mergeRequestId={}, reason={}", mergeRequest.getId(), reason);
            return false;
        }
        boolean changed = fillUnknownMerge(mergeRequest, merge.user(), merge.mergedAt(), merge.commitSha());
        if (changed) refresh(mergeRequest);
        return changed;
    }

    /** The index of items reads the rows, so they are written first. */
    private void refresh(MergeRequest mergeRequest) {
        mergeRequests.flush();
        items.refresh(mergeRequest.itemKind(), List.of(mergeRequest.getId()));
    }

    /** Keeps readiness unknown after a review event until a read gives the whole of it. */
    public void forgetReviewReadiness(MergeRequest mergeRequest) {
        forgetReadiness(mergeRequest);
    }

    /**
     * Records one read's answer on the approvals with the merge status that GitLab computed from the same approvals.
     * The caller has accepted the read as the newest about the reviews ({@link MergeRequest#takesReviewSnapshotAt}).
     *
     * <p>GitLab says {@code approved} also of a project that requires no approval, when nobody gave one. So its list of
     * approvers decides too. The stored approvals cannot: they leave out an erased person, whose approval still counts.
     *
     * @param approved GitLab's answer, or null where it did not say or still works it out
     * @param approvers GitLab's list, or null where it was not read whole
     * @param detailedMergeStatus GitLab's word, in any case
     * @return whether anything changed
     */
    static boolean recordReviewSnapshot(
            MergeRequest mergeRequest,
            @Nullable Boolean approved,
            @Nullable List<GitLabUserLookup> approvers,
            @Nullable String detailedMergeStatus) {
        if (Boolean.TRUE.equals(approved)) approved = approvers == null ? null : !approvers.isEmpty();
        String status = detailedMergeStatus == null ? null : detailedMergeStatus.toLowerCase(Locale.ROOT);
        boolean changed = !Objects.equals(mergeRequest.getApproved(), approved)
                || !Objects.equals(mergeRequest.getDetailedMergeStatus(), status);
        mergeRequest.setApproved(approved);
        mergeRequest.setDetailedMergeStatus(status);
        return changed;
    }

    /**
     * Leaves what GitLab said about merging unknown: for new commits, or an approval, a withdrawal or a reset of
     * approvals. The approvals themselves stay as recorded. A project can keep them across a push, and a reset does not
     * say whose went. The read after the event, or the next sync, says which still stand.
     *
     * @return whether anything changed
     */
    static boolean forgetReadiness(MergeRequest mergeRequest) {
        boolean changed = mergeRequest.getApproved() != null || mergeRequest.getDetailedMergeStatus() != null;
        mergeRequest.setApproved(null);
        mergeRequest.setDetailedMergeStatus(null);
        return changed;
    }

    /**
     * Whether GitLab is still working out the merge request's status after a change: {@code checking} while it
     * computes mergeability, {@code approvals_syncing} while it recomputes approvals after a push. Neither its
     * mergeability nor its approvals are settled then.
     *
     * @see <a href="https://docs.gitlab.com/api/merge_request_approvals/#prevent-approval-resets-in-automated-merge-requests">GitLab
     *     merge request approvals API</a>
     */
    static boolean isSettling(@Nullable String detailedMergeStatus) {
        return "checking".equalsIgnoreCase(detailedMergeStatus)
                || "approvals_syncing".equalsIgnoreCase(detailedMergeStatus);
    }

    /**
     * Makes the approvals those that GitLab lists. A person who is new on the list gets a row, or their withdrawn row
     * stands again. A person who is no longer on it has withdrawn. An erased person is left out on both sides.
     *
     * @param syncApprovers the whole list, or null when it is unknown. The approvals then stay.
     * @param context null for a caller that must report nothing
     */
    void reconcileApprovals(
            @Nullable List<GitLabUserLookup> syncApprovers,
            MergeRequest mergeRequest,
            @Nullable ProcessingContext context,
            GitLabApprovalClient.@Nullable Snapshot approvalRows) {
        if (syncApprovers == null) return;
        Project project = mergeRequest.getProject();
        long providerId = project.getProviderId();
        var nativeDates = mergeRequest.isMerged() && approvalRows != null
                ? approvalRows.datesFor(
                        project.getNativeId(), mergeRequest.getNativeId(), mergeRequest.getIid(), syncApprovers)
                : null;
        Instant now = context != null ? context.observedAt() : Instant.now();
        Map<Long, Approval> stored = new LinkedHashMap<>();
        for (Approval approval : approvals.findByMergeRequest_Id(mergeRequest.getId()))
            stored.put(approval.getUser().getNativeId(), approval);

        Set<Long> listed = new HashSet<>();
        for (GitLabUserLookup approver : syncApprovers) {
            var globalId = approver.globalId();
            if (globalId == null || approver.username() == null) continue;
            long approverId;
            try {
                approverId = GitLabSyncConstants.extractNumericId(globalId);
            } catch (IllegalArgumentException invalidId) {
                log.warn("Skipped approval: reason=invalidApproverId");
                continue;
            }
            if (erased(providerId, approverId)) continue;
            User user = gitLabUserService.findOrCreateUser(approver, providerId);
            if (user == null || !listed.add(approverId)) continue;

            Approval approval = stored.get(approverId);
            boolean given = approval == null || approval.getWithdrawnAt() != null;
            if (approval == null) {
                approval = new Approval();
                approval.setMergeRequest(mergeRequest);
                approval.setUser(user);
            }
            Instant date = nativeDates == null ? null : nativeDates.get(approverId);
            if (given) {
                // An approval that stands again is a new act. The list does not name its time, so it does not take
                // the time of the withdrawn one.
                approval.setWithdrawnAt(null);
                approval.setApprovedAt(date);
            } else if (nativeDates != null || !mergeRequest.isMerged()) {
                approval.setApprovedAt(date);
            }
            approval = approvals.save(approval);
            if (given && context != null) eventPublisher.publishEvent(submitted(approval, mergeRequest, user, context));
        }

        for (Approval approval : stored.values()) {
            User user = approval.getUser();
            long userId = user.getNativeId();
            if (approval.getWithdrawnAt() != null || listed.contains(userId) || erased(providerId, userId)) continue;
            approval.setWithdrawnAt(now);
            log.debug("Approval withdrawn: mergeRequestId={}, approvalId={}", mergeRequest.getId(), approval.getId());
            if (context != null) {
                eventPublisher.publishEvent(new ScmDomainEvent.ReviewDismissed(
                        GitLabPayloads.review(
                                approval.getId(),
                                PullRequestReview.State.DISMISSED,
                                mergeRequest,
                                user,
                                approvalsUrl(mergeRequest),
                                approval.getApprovedAt()),
                        context.event()));
            }
        }
    }

    private static ScmDomainEvent.ReviewSubmitted submitted(
            Approval approval, MergeRequest mergeRequest, User user, ProcessingContext context) {
        return new ScmDomainEvent.ReviewSubmitted(
                GitLabPayloads.review(
                        approval.getId(),
                        PullRequestReview.State.APPROVED,
                        mergeRequest,
                        user,
                        approvalsUrl(mergeRequest),
                        approval.getApprovedAt()),
                context.event());
    }

    private static @Nullable String approvalsUrl(MergeRequest mergeRequest) {
        return mergeRequest.getWebUrl() == null ? null : mergeRequest.getWebUrl() + "#approvals";
    }

    /**
     * Makes the reviewers those that GitLab lists, each with the state that GitLab gives them. A reviewer already
     * listed keeps their row, with who asked them and when. The list is a dated snapshot: one received before the
     * stored one changes nothing.
     *
     * @param syncReviewers the whole list, or null when it is unknown. The reviewers then stay.
     * @return whether anything changed
     */
    boolean updateSyncReviewers(
            @Nullable List<SyncReviewerData> syncReviewers, MergeRequest mergeRequest, ProcessingContext context) {
        if (syncReviewers == null) return false;
        long providerId = mergeRequest.getProviderId();
        Map<User, @Nullable String> listed = new LinkedHashMap<>();
        var states = new ArrayList<@Nullable String>();
        for (SyncReviewerData reviewer : syncReviewers) {
            states.add(reviewer.reviewState());
            GitLabUserLookup lookup = reviewer.user();
            // An erased person is asked for no review again (#6188).
            if (gitLabUserService.isErased(lookup, providerId)) continue;
            User user = gitLabUserService.findOrCreateUser(lookup, providerId);
            if (user != null) listed.put(user, reviewer.reviewState());
        }
        return replaceReviewers(mergeRequest, listed, states, context.observedAt());
    }

    /**
     * @param listed each reviewer with the state that GitLab sent. Where it sent none, the stored one stands: a
     *     webhook can send none, and a reviewer who lost access to the merge request has none in GraphQL. A state that
     *     Hephaestus does not know clears the stored one.
     */
    boolean replaceReviewers(
            MergeRequest mergeRequest,
            Map<User, @Nullable String> listed,
            List<@Nullable String> states,
            Instant observedAt) {
        if (!mergeRequest.takesReviewSnapshotAt(observedAt)) return false;
        boolean requested =
                states.stream().anyMatch(sent -> sent != null && state(sent) == Reviewer.State.REQUESTED_CHANGES);
        // Without the state of a reviewer, a stored request for changes can still be theirs.
        if (!requested && states.contains(null)) requested = mergeRequest.isChangesRequested();
        Map<Long, Reviewer> stored = new HashMap<>();
        for (Reviewer reviewer : reviewers.findByMergeRequest_Id(mergeRequest.getId()))
            stored.put(reviewer.getUser().getId(), reviewer);
        boolean changed = mergeRequest.isChangesRequested() != requested;
        mergeRequest.setChangesRequested(requested);
        for (var entry : listed.entrySet()) {
            User user = entry.getKey();
            String sent = entry.getValue();
            Reviewer reviewer = stored.remove(user.getId());
            if (reviewer == null) {
                reviewer = new Reviewer(mergeRequest, user);
                reviewer.setState(sent == null ? null : state(sent));
                reviewers.save(reviewer);
                changed = true;
            } else if (sent != null && reviewer.getState() != state(sent)) {
                reviewer.setState(state(sent));
                // The list does not say when. A note of GitLab dates a request for changes.
                reviewer.setStateChangedAt(null);
                changed = true;
            }
        }
        if (!stored.isEmpty()) {
            reviewers.deleteAll(stored.values());
            changed = true;
        }
        return changed;
    }

    /**
     * Records who asked each of {@code people} for a review, and when. A person who is no reviewer now gets no row,
     * and a later request stays.
     */
    void recordRequests(MergeRequest mergeRequest, List<User> people, Instant at, @Nullable User by) {
        Map<Long, Reviewer> stored = new HashMap<>();
        for (Reviewer reviewer : reviewers.findByMergeRequest_Id(mergeRequest.getId()))
            stored.put(reviewer.getUser().getId(), reviewer);
        for (User person : people) {
            Reviewer reviewer = stored.get(person.getId());
            if (reviewer == null
                    || (reviewer.getRequestedAt() != null
                            && reviewer.getRequestedAt().isAfter(at))) continue;
            reviewer.setRequestedAt(at);
            reviewer.setRequestedBy(by);
        }
    }

    private static Reviewer.@Nullable State state(String sent) {
        Reviewer.State state = Reviewer.State.of(sent);
        if (state == null) log.warn("Stored the reviewer without a state: reason=unknownGitLabState");
        return state;
    }
}
