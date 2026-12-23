package de.tum.cit.aet.hephaestus.work.scm.domain.item;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.evidence.capture.CaptureContribution;
import de.tum.cit.aet.hephaestus.work.evidence.capture.CaptureRequest;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.GeneralReviewCommentContentSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.IssueContentSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.LinkedWorkItemContentSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.PullRequestContentSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.RepositoryTreeContentSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.ReviewRepositoryPreparer;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.ReviewThreadContentSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.ScmCaptureContext;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.ScmCapturePreparation;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.ScmCapturedWork;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.ScmDiffVersionSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.ScmDiscussionSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue.UnstoredNotes;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreview.PullRequestReview;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitRepositoryManager.GitOperationException;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemLabel;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemSnapshot;
import de.tum.cit.aet.hephaestus.work.spi.ReviewRequestReason;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * Prepares the evidence of SCM work: the capture of the current work or of what an occasion retained. The caller has
 * already pinned the item and checked current access to it.
 */
@Slf4j
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ScmWorkCapture {
    private final PullRequestContentSource pullContent;
    private final IssueContentSource issueContent;
    private final GeneralReviewCommentContentSource generalComments;
    private final ReviewThreadContentSource threads;
    private final LinkedWorkItemContentSource linked;
    private final RepositoryTreeContentSource repositoryTree;
    private final ScmCaptureContributors contributors;
    private final ScmRangeAuthors rangeAuthors;
    private final ReviewRepositoryPreparer preparer;
    private final ScmWorkLookup workLookup;
    private final ScmRetainedOccasionEvidence occasionEvidence;
    private final List<ScmDiffVersionSource> diffVersions;
    private final Clock clock;

    /** Names {@code people} as contributors, with one read of their providers. */
    Function<User, ScmCaptureConsent.Contributor> contributorsFor(Collection<User> people) {
        return contributors.contributorsFor(people);
    }

    boolean readsDiscussion(ItemKind kind, CaptureRequest request) {
        if (kind.equals(ScmItemEvents.ISSUE)) return request.sources().contains(IssueContentSource.COMMENTS);
        return retains(kind) && request.sources().stream().anyMatch(ScmDiscussionSource.PULL_REQUEST::contains);
    }

    Optional<ScmDiscussionSource.Target> missingDiscussion(Issue work, IntegrationKind kind) {
        if (kind == IntegrationKind.GITLAB) {
            var notes = work.getDiscussionUnstoredNotes();
            if (notes == null) return Optional.of(ScmDiscussionSource.Target.of(work));
            // GitLab counts even the notes that we could not store. Sync owns the next read of a known gap.
            if (!(work instanceof PullRequest) && work.getCommentsCount() != null && notes != UnstoredNotes.NONE)
                return Optional.empty();
        }
        boolean reachedEnd = work instanceof PullRequest pull
                ? Boolean.TRUE.equals(pull.getDiscussionReadWhole())
                : issueContent.commentsComplete(work);
        return reachedEnd ? Optional.empty() : Optional.of(ScmDiscussionSource.Target.of(work));
    }

    /** The item kinds whose event reviews read only what their occasion retained. */
    static boolean retains(ItemKind kind) {
        return kind.equals(ScmItemEvents.PULL_REQUEST) || kind.equals(ScmItemEvents.PULL_REQUEST_REVIEW);
    }

    /**
     * Whether a capture of pull request work under {@code request} reads the clone of its reviewed repository, which it
     * fetches before its transaction. {@link ScmCapturePreparation#prepare} refuses a read that no fetch preceded.
     */
    boolean readsClone(ItemKind kind, CaptureRequest request) {
        var sources = request.sources();
        return retains(kind)
                && preparer.isEnabled()
                && (PullRequestContentSource.readsClone(sources, request.permittedSources())
                        || LinkedWorkItemContentSource.readsClone(sources)
                        || RepositoryTreeContentSource.readsClone(sources));
    }

    /** Whether a review of this kind reads the commits of a pull request. */
    boolean readsCommits(ItemKind kind) {
        return retains(kind) && preparer.isEnabled();
    }

    /** The reviewed repository of {@code pinned}: the occasion's work for an event review, else the current work. */
    ReviewRepositoryPreparer.Remote reviewedRepository(ItemSnapshot pinned, @Nullable UUID eventId) {
        var item = pinned.item();
        if (eventId != null)
            return preparer.remote(
                    pinned, occasionEvidence.occasion(item, eventId).work());
        var current = workLookup.current(item);
        return preparer.remote(pinned, ScmCapturedWork.of(current.work(), current.review()));
    }

    /** Fetches the reviewed repository; the caller runs it with no transaction. */
    void fetch(ReviewRepositoryPreparer.Remote reviewed) {
        preparer.fetch(reviewed);
    }

    /**
     * Why a review of this range waits: its commits cannot be read, or one of them names somebody who is not known, so
     * nobody can say whether that person allows it. Empty when every person is known; {@link #capture} asks them. The
     * caller runs it with no transaction.
     */
    Optional<ReviewRequestReason> hold(ReviewRepositoryPreparer.Remote reviewed) {
        ReviewRepositoryPreparer.PreparedReview range;
        ScmRangeAuthors.People people;
        try {
            range = preparer.prepareNow(reviewed);
            people = rangeAuthors.of(range);
        } catch (GitOperationException unreadable) {
            return unreadable(reviewed, unreadable);
        } catch (ItemCaptureException unreadable) {
            if (unreadable.code() != ItemCaptureCode.SOURCE_NOT_READY
                    && unreadable.code() != ItemCaptureCode.VERSION_UNAVAILABLE) throw unreadable;
            return unreadable(reviewed, unreadable);
        }
        return people.complete() ? Optional.empty() : Optional.of(ReviewRequestReason.COMMIT_AUTHOR_UNKNOWN);
    }

    private static Optional<ReviewRequestReason> unreadable(
            ReviewRepositoryPreparer.Remote reviewed, RuntimeException cause) {
        log.warn(
                "Review waits for commits that cannot be read: workspaceId={}, repositoryId={}, error={}",
                reviewed.key().workspaceId(),
                reviewed.key().repositoryId(),
                cause.getClass().getSimpleName());
        return Optional.of(ReviewRequestReason.COMMITS_UNREADABLE);
    }

    void fetchDiffVersion(ReviewRepositoryPreparer.Remote reviewed, ScmCapturePreparation preparation) {
        var kind = reviewed.kind();
        if (kind == IntegrationKind.GITHUB) return;
        preparation.fetchDiffVersion(() -> {
            var reader = diffVersions.stream()
                    .filter(source -> source.kind() == kind)
                    .findFirst()
                    .orElseThrow(() -> new ItemCaptureException(
                            ItemCaptureCode.SOURCE_NOT_READY, "Diff version reader unavailable"));
            var work = reviewed.work();
            return reader.capture(
                    reviewed.key().workspaceId(),
                    work.repositoryPath(),
                    work.number(),
                    Objects.requireNonNull(work.base()),
                    Objects.requireNonNull(work.head()));
        });
    }

    /**
     * {@code labels} as a model may read them: a capture would leave out the words of a person who refuses, and a
     * review is titled after its pull request, whose title is the words of the pull request's author.
     */
    Map<Long, ItemLabel> modelLabels(Map<Long, ItemLabel> labels, Collection<ItemRef> refs) {
        var readable = new HashMap<>(labels);
        var titled = refs.stream()
                .filter(ref -> ref.kind().equals(ScmItemEvents.PULL_REQUEST_REVIEW) && ref.sourceId() != null)
                .toList();
        var reviews = workLookup.withPullRequestAuthor(titled.stream()
                .map(ref -> Objects.requireNonNull(ref.sourceId()))
                .collect(Collectors.toSet()));
        var contributor = contributors.contributorsFor(reviews.values().stream()
                .map(PullRequestReview::getPullRequest)
                .filter(Objects::nonNull)
                .map(PullRequest::getAuthor)
                .filter(Objects::nonNull)
                .toList());
        for (var ref : titled) {
            var review = reviews.get(Objects.requireNonNull(ref.sourceId()));
            var pull = review == null ? null : review.getPullRequest();
            var author = pull == null ? null : pull.getAuthor();
            if (author == null || !contributors.mayRead(contributor.apply(author)))
                readable.computeIfPresent(ref.itemId(), (id, label) -> label.withoutTitle());
        }
        return Map.copyOf(readable);
    }

    /**
     * Captures {@code work} as pinned, or what {@code occasion} retained of it. Every subject must consent, including
     * one only the occasion still names; the capture leaves out the words of anyone else who refuses.
     * {@code preparation} holds the fetch that ran before the transaction.
     */
    CaptureContribution capture(
            ItemSnapshot pinned,
            CaptureRequest request,
            Issue work,
            @Nullable PullRequestReview review,
            @Nullable ScmOccasionEvidence occasion,
            ScmCapturePreparation preparation) {
        List<ScmCaptureConsent.Contributor> retained = new ArrayList<>();
        List<ScmCaptureConsent.Contributor> retainedOthers = new ArrayList<>();
        if (occasion != null)
            for (var participant : occasion.participants())
                (occasion.subject(participant) ? retained : retainedOthers).add(participant.contributor());
        var stored = occasion != null ? occasion.work() : ScmCapturedWork.of(work, review);
        var captured = occasion == null ? null : occasion.captured();
        var capturedAt = clock.instant();
        var commitPeople = commitPeople(
                new ScmCaptureContext(pinned, request, stored, preparation, capturedAt, captured, Set.of()));
        var leftOut = contributors.require(work, review, request.sources(), commitPeople.userIds(), retained);
        contributors.requireNamed(retainedOthers);
        // The retained author can differ from the author the stored work names now, so decide by the identity kept.
        if (occasion != null
                && captured != null
                && occasion.participants().stream()
                        .anyMatch(participant -> !occasion.subject(participant)
                                && occasion.authored(participant)
                                && !contributors.admits(participant.contributor())))
            captured = captured.withAuthorLeftOut();
        var permittedRequest = request;
        if (request.sources().contains(PullRequestContentSource.CORE)
                && !request.sources().contains(PullRequestContentSource.DIFF)
                && request.permittedSources().contains(PullRequestContentSource.DIFF)
                && !(commitPeople.complete()
                        && contributors.permitsCommitRecords(work, review, commitPeople.userIds(), retained))) {
            // Withheld commit words do not withdraw the separately permitted pull request metadata.
            var permitted = new HashSet<>(request.permittedSources());
            permitted.remove(PullRequestContentSource.DIFF);
            permittedRequest = request.withPermittedSources(permitted);
        }
        return compose(new ScmCaptureContext(
                pinned, permittedRequest, stored, preparation, capturedAt, captured, leftOut));
    }

    /**
     * The people of the commits whose words or changes this capture holds; nobody when it holds none, or when the clone is
     * not available. The request checked the same range ({@link #hold}). When a link went since, a capture of the changes
     * refuses the version: its practices did not run, and the next request gives the reason.
     */
    private ScmRangeAuthors.People commitPeople(ScmCaptureContext context) {
        var sources = context.request().sources();
        boolean changes =
                sources.contains(PullRequestContentSource.DIFF) || RepositoryTreeContentSource.readsClone(sources);
        if (!readsCommits(context.pinned().item().kind())
                || !(changes
                        || PullRequestContentSource.readsClone(
                                sources, context.request().permittedSources()))) return ScmRangeAuthors.People.NONE;
        var range = context.preparation().prepare(preparer, context);
        if (range == null) return ScmRangeAuthors.People.NONE;
        var people = rangeAuthors.of(range);
        if (changes && !people.complete())
            throw new ItemCaptureException(
                    ItemCaptureCode.VERSION_UNAVAILABLE, "A person of the pinned commits is no longer known");
        return people;
    }

    @SuppressWarnings("ReferenceEquality") // Throwable.addSuppressed rejects the same exception instance.
    private CaptureContribution compose(ScmCaptureContext context) {
        List<CaptureContribution> contributions = new ArrayList<>();
        try {
            if (context.pinned().item().kind().equals(ScmItemEvents.ISSUE))
                contributions.add(
                        issueContent.capture(context, context.request().sources()));
            else {
                contributions.add(pullContent.capture(context, context.request().sources()));
                contributions.add(
                        generalComments.capture(context, context.request().sources()));
                contributions.add(threads.capture(context, context.request().sources()));
                contributions.add(linked.capture(context, context.request().sources()));
                contributions.add(
                        repositoryTree.capture(context, context.request().sources()));
            }
            return ScmCaptureContributions.combine(contributions);
        } catch (RuntimeException failure) {
            try {
                CaptureContribution.closeAll(contributions);
            } catch (Exception cleanupFailure) {
                if (cleanupFailure != failure) failure.addSuppressed(cleanupFailure);
            }
            throw failure;
        }
    }
}
