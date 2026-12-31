package de.tum.cit.aet.hephaestus.work.scm.domain.item;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.evidence.capture.CaptureContribution;
import de.tum.cit.aet.hephaestus.work.evidence.capture.CaptureRequest;
import de.tum.cit.aet.hephaestus.work.evidence.capture.CapturedReferences;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.GeneralReviewCommentContentSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.IssueContentSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.IssueMentions;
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
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemLabel;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemSnapshot;
import java.time.Clock;
import java.util.ArrayDeque;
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
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import tools.jackson.databind.node.ObjectNode;

/**
 * Prepares the evidence of SCM work: the capture of the current work or of what an occasion retained. The caller has
 * already pinned the item and checked current access to it.
 */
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
        if (IntegrationKind.GITLAB.equals(kind)) {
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

    Optional<Set<PersonIdentity>> changeAuthors(ItemSnapshot pinned) {
        var remote = reviewedRepository(pinned, null);
        return preparer.inMirror(remote).flatMap(contributors::changeAuthors);
    }

    /** The issues that the words of {@code pinned} name, also in its commit messages if {@code commits} asks for them. */
    IssueMentions issueMentions(ItemSnapshot pinned, boolean commits) {
        var remote = reviewedRepository(pinned, null);
        return linked.mentions(
                remote.work(), commits ? preparer.inMirror(remote).orElse(null) : null);
    }

    /** The range of {@code pinned}, or empty if the mirror lacks it or one of its people may not be read. */
    Optional<CommitRange> commitRange(ItemSnapshot pinned) {
        var remote = reviewedRepository(pinned, null);
        return preparer.inMirror(remote)
                .filter(range -> contributors.changeAuthors(range).isPresent())
                .map(range -> new CommitRange(range, remote.work()));
    }

    void readCommits(CommitRange commits, Consumer<ObjectNode> consumer) {
        pullContent.readCommits(commits.range(), commits.work(), consumer);
    }

    record CommitRange(ReviewRepositoryPreparer.PreparedReview range, ScmCapturedWork work) {}

    /** Fetches the reviewed repository; the caller runs it with no transaction. */
    void fetch(ReviewRepositoryPreparer.Remote reviewed) {
        preparer.fetch(reviewed);
    }

    /** Fetches only a range that the mirror lacks; the caller runs it with no transaction. Returns whether it fetched. */
    boolean fetchMissing(ReviewRepositoryPreparer.Remote reviewed) {
        if (preparer.inMirror(reviewed).isPresent()) return false;
        preparer.fetch(reviewed);
        return true;
    }

    void fetchDiffVersion(ReviewRepositoryPreparer.Remote reviewed, ScmCapturePreparation preparation) {
        var kind = reviewed.kind();
        if (IntegrationKind.GITHUB.equals(kind)) return;
        preparation.fetchDiffVersion(() -> {
            var reader = diffVersions.stream()
                    .filter(source -> source.kind().equals(kind))
                    .findFirst()
                    .orElseThrow(() -> new ItemCaptureException(
                            ItemCaptureCode.SOURCE_NOT_READY, "Diff version reader unavailable"));
            var work = reviewed.work();
            return reader.capture(
                    reviewed.key().workspaceId(),
                    reviewed.connectionId(),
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
                .filter(ref -> ref.kind().equals(ScmItemEvents.PULL_REQUEST_REVIEW))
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
     * What a capture of {@code verified} may read for {@code request}. Every subject must consent, including
     * one only the occasion still names; the capture leaves out the words of anyone else who refuses.
     * {@code preparation} holds the fetch that ran before the transaction.
     */
    private ScmCaptureContext context(
            ItemSnapshot pinned, CaptureRequest request, VerifiedWork verified, ScmCapturePreparation preparation) {
        var work = verified.work().work();
        var review = verified.work().review();
        var occasion = verified.occasion();
        List<ScmCaptureConsent.Contributor> retained = new ArrayList<>();
        List<ScmCaptureConsent.Contributor> retainedOthers = new ArrayList<>();
        if (occasion != null)
            for (var participant : occasion.participants())
                (occasion.subject(participant) ? retained : retainedOthers).add(participant.contributor());
        var stored = occasion != null ? occasion.work() : ScmCapturedWork.of(work, review);
        CapturedReferences.repository(stored.repositoryId());
        var captured = occasion == null ? null : occasion.captured();
        var capturedAt = clock.instant();
        var commitPeople = commitPeople(
                new ScmCaptureContext(pinned, request, stored, preparation, capturedAt, captured, Set.of()));
        var leftOut = contributors.require(work, review, request.sources(), commitPeople, retained);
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
                        && contributors.permitsCommitRecords(work, review, commitPeople, retained))) {
            // Withheld commit words do not withdraw the separately permitted pull request metadata.
            var permitted = new HashSet<>(request.permittedSources());
            permitted.remove(PullRequestContentSource.DIFF);
            permittedRequest = request.withPermittedSources(permitted);
        }
        return new ScmCaptureContext(pinned, permittedRequest, stored, preparation, capturedAt, captured, leftOut);
    }

    /**
     * The people of the commits whose words or changes this capture holds; nobody when it holds none, or when the clone is
     * not available. The request checked the same range ({@link ScmReviewHold}). When a link went since, a capture of the changes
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
        var people = contributors.commitPeople(range);
        if (changes && !people.complete())
            throw new ItemCaptureException(
                    ItemCaptureCode.VERSION_UNAVAILABLE, "A person of the pinned commits is no longer known");
        return people;
    }

    /** The pinned work as a snapshot found it: the current work, or what {@code occasion} retained of it. */
    record VerifiedWork(ScmWorkLookup.Work work, @Nullable ScmOccasionEvidence occasion) {}

    private record PreparedTree(ScmCaptureContext context, CaptureContribution contribution) {}

    /** Refuses a capture of work whose connection or people changed since it was pinned. */
    static void requireUnchanged(ItemSnapshot pinned, ItemSnapshot verified) {
        if (!Objects.equals(verified.integration(), pinned.integration())
                || !verified.roles().equals(pinned.roles())) throw ScmVersion.versionUnavailable();
    }

    /**
     * Each request's capture in one snapshot. The tree of a pull request is prepared before it, with no transaction, because
     * the copy of a large repository takes longer than a transaction may last. {@code verified} checks the pin and the
     * access in the snapshot, and also before a tree. A failure releases every tree and contribution.
     */
    List<CaptureContribution> captureEach(
            ItemSnapshot pinned,
            List<CaptureRequest> requests,
            ScmCapturePreparation preparation,
            ScmItemTransactions transactions,
            Supplier<VerifiedWork> verified) {
        boolean mayReadTree = retains(pinned.item().kind());
        var trees = new ArrayDeque<PreparedTree>();
        var composed = new ArrayList<CaptureContribution>();
        try {
            var treeRequests = requests.stream()
                    .filter(request -> mayReadTree && RepositoryTreeContentSource.readsClone(request.sources()))
                    .toList();
            if (!treeRequests.isEmpty()) {
                var contexts = transactions.snapshot(() -> {
                    var work = verified.get();
                    return treeRequests.stream()
                            .map(request -> context(pinned, request, work, preparation))
                            .toList();
                });
                for (var context : contexts) trees.add(new PreparedTree(context, repositoryTree.prepare(context)));
            }
            return transactions.snapshot(() -> {
                var work = verified.get();
                for (var request : requests) {
                    var tree = treeRequests.contains(request) ? trees.getFirst() : null;
                    composed.add(capture(context(pinned, request, work, preparation), tree));
                    if (tree != null) trees.removeFirst();
                }
                return List.copyOf(composed);
            });
        } catch (RuntimeException | Error failure) {
            CaptureContribution.release(composed, failure);
            CaptureContribution.release(
                    trees.stream().map(PreparedTree::contribution).toList(), failure);
            throw failure;
        }
    }

    private CaptureContribution capture(ScmCaptureContext context, @Nullable PreparedTree tree) {
        if (tree != null && !tree.contribution().directories().isEmpty()) {
            var authorized = preparer.authorize(context);
            var expected = tree.context().work();
            var current = context.work();
            var range = Objects.requireNonNull(tree.context().preparation().prepared());
            if (!range.key().equals(authorized)
                    || expected.sourceId() != current.sourceId()
                    || !Objects.equals(expected.head(), current.head())
                    || !Objects.equals(expected.base(), current.base()))
                throw new ItemCaptureException(
                        ItemCaptureCode.VERSION_UNAVAILABLE, "Prepared tree does not match the review");
        }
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
            }
            if (tree == null) return ScmCaptureContributions.combine(contributions);

            // The caller owns the prepared tree until this contribution takes it over.
            var withTree = new ArrayList<>(contributions);
            withTree.add(tree.contribution());
            return ScmCaptureContributions.combine(withTree);
        } catch (RuntimeException | Error failure) {
            CaptureContribution.release(contributions, failure);
            throw failure;
        }
    }
}
