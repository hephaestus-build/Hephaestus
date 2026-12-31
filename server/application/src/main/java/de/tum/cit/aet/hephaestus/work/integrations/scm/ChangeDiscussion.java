package de.tum.cit.aet.hephaestus.work.integrations.scm;

import com.fasterxml.jackson.annotation.JsonIgnore;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.evidence.ClasspathSourceCatalogRegistry;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.PullRequestContentSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.ReviewThreadContentSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.ScmDiscussionSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.issuecomment.IssueCommentRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmCaptureConsent;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemSourceAccess;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreview.PullRequestReview;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreview.PullRequestReviewRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreviewcomment.PullRequestReviewComment;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreviewcomment.PullRequestReviewCommentRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreviewthread.PullRequestReviewThread;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.spi.DeliveredPullRequestCommentLookup;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ReviewCommand;
import de.tum.cit.aet.hephaestus.work.spi.SourceReadAudience;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Component;

/** All that people said on a pull request, as one purpose may read it, and what the mirror does not hold of it. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ChangeDiscussion {
    private final PullRequestReviewRepository reviews;
    private final PullRequestReviewCommentRepository comments;
    private final IssueCommentRepository generalComments;
    private final DeliveredPullRequestCommentLookup deliveries;
    private final ItemIndexService index;
    private final ScmItemSourceAccess access;
    private final ScmCaptureConsent consent;
    private final ClasspathSourceCatalogRegistry catalog;

    /**
     * The order of each list is the same in every server, because a reader hashes this record.
     *
     * @param related the items of the reviews in this record
     */
    public record Said(
            List<Decision> decisions, List<Inline> inline, List<Comment> general, Gaps gaps, List<Long> related) {
        public Said {
            decisions = List.copyOf(decisions);
            inline = List.copyOf(inline);
            general = List.copyOf(general);
            related = List.copyOf(related);
        }

        /** The people whose words are in this record. */
        public List<PersonIdentity> writers() {
            return Stream.of(
                            decisions.stream().map(Decision::writer),
                            inline.stream().map(Inline::writer),
                            general.stream().map(Comment::writer))
                    .flatMap(Function.identity())
                    .distinct()
                    .toList();
        }

        public static final Said NOTHING = new Said(List.of(), List.of(), List.of(), Gaps.NONE, List.of());
    }

    /**
     * A comment on the pull request itself, on no line.
     *
     * @param byAuthor whether the author of the change wrote it, or null if the author is not known
     */
    public record Comment(
            long nativeId,
            String author,
            @Nullable Boolean byAuthor,
            Instant createdAt,
            @Nullable Instant updatedAt,
            String body,
            @JsonIgnore PersonIdentity writer)
            implements Entry {}

    /** What the provider holds and this snapshot does not, each named for a reader. */
    public record Gaps(List<String> decisions, List<String> discussion) {
        public Gaps {
            decisions = List.copyOf(decisions);
            discussion = List.copyOf(discussion);
        }

        public static final Gaps NONE = new Gaps(List.of(), List.of());
    }

    public sealed interface Entry permits Comment, Inline {
        long nativeId();

        String author();

        Instant createdAt();

        /** Never a part of the text that a reader gets. */
        PersonIdentity writer();
    }

    /**
     * @param byAuthor whether the author of the change gave it, or null if the author is not known
     * @param bot whether the provider says that the account is automated
     */
    public record Decision(
            long nativeId,
            String author,
            long authorId,
            @Nullable Boolean byAuthor,
            boolean bot,
            Instant submittedAt,
            @Nullable String commitId,
            PullRequestReview.State state,
            boolean dismissed,
            @Nullable String body,
            @JsonIgnore PersonIdentity writer) {}

    public record Position(
            String path,
            String commit,
            @Nullable Integer startLine,
            @Nullable Integer line,
            PullRequestReviewComment.@Nullable Side startSide,
            PullRequestReviewComment.@Nullable Side side) {}

    /**
     * @param byAuthor whether the author of the change wrote it, or null if the author is not known
     * @param resolvedAt when the thread was resolved, if the provider told it
     */
    public record Inline(
            long nativeId,
            String author,
            @Nullable Boolean byAuthor,
            Instant createdAt,
            @Nullable Instant updatedAt,
            String body,
            @Nullable String thread,
            PullRequestReviewThread.@Nullable State resolution,
            @Nullable Instant resolvedAt,
            @Nullable Boolean outdated,
            @Nullable Position position,
            @Nullable Long replyToFeedback,
            @JsonIgnore PersonIdentity writer)
            implements Entry {}

    /** The caller has admitted {@code item} and its connection for this purpose. */
    public Said read(
            ItemRef item,
            PullRequest pull,
            IdentityProviderLookup.Provider provider,
            IntegrationKind kind,
            SourceUsePurpose purpose) {
        var posted = deliveries.findForPullRequest(item.workspaceId(), pull.getId(), ScmItemEvents.PULL_REQUEST);
        boolean submitted = provider.type().submitsReviews();
        Set<Long> related = new LinkedHashSet<>();
        List<Decision> decisions = new ArrayList<>();
        List<String> decisionGaps = new ArrayList<>();
        List<String> discussionGaps = new ArrayList<>();
        // The provider's own paging set this mark. Without it the mirror can hold a part and look whole.
        var limitation =
                ScmDiscussionSource.limitation(kind, pull.getDiscussionReadWhole(), pull.getDiscussionUnstoredNotes());
        if (limitation != null) {
            decisionGaps.add(unread(provider, limitation));
            discussionGaps.add(unread(provider, limitation));
        }
        if (catalog.isSourceUsePermitted(ReviewThreadContentSource.KIND, purpose)) {
            var recent = reviews.findRecentByPullRequestIdWithAuthor(
                    pull.getId(), !submitted, Set.of(PullRequestReview.State.PENDING), Pageable.unpaged());
            // The row of an erased reviewer is used again there, so nobody can say whose decision it was.
            if (!submitted)
                recent = recent.stream()
                        .filter(review -> review.getAuthor() != null)
                        .toList();
            var admitted = admitted(
                    item,
                    ScmItemEvents.PULL_REQUEST_REVIEW,
                    item.itemId(),
                    recent.stream().map(PullRequestReview::getId).toList(),
                    purpose);
            int leftOut = 0;
            int unchecked = 0;
            for (var review : recent.reversed()) {
                if (posted.reviews().contains(review.getNativeId()) || ReviewCommand.matches(review.getBody()))
                    continue;
                var target = admitted.get(review.getId());
                Decision value = target == null ? null : decision(review, provider);
                if (target != null && value != null) {
                    decisions.add(value);
                    related.add(target.itemId());
                } else if (decides(review)) {
                    if (target == null) unchecked++;
                    else leftOut++;
                }
            }
            if (unchecked > 0)
                decisionGaps.add(plural(unchecked, "review") + " that Hephaestus could not check for permission");
            if (leftOut > 0) decisionGaps.add(withheld(leftOut, "review"));
        }
        List<Inline> discussion = new ArrayList<>();
        List<Comment> general = List.of();
        if (catalog.isSourceUsePermitted(PullRequestContentSource.COMMENTS, purpose)) {
            int leftOut = 0;
            for (var comment : comments.findRecentWithContextByPullRequestId(
                            pull.getId(), kind.name(), Pageable.unpaged())
                    .reversed()) {
                if (posted.inline().contains(comment.getNativeId()) || ReviewCommand.matches(comment.getBody()))
                    continue;
                var at = comment.getCreatedAt();
                var body = comment.getBody();
                var author = comment.getAuthor();
                var writer = admit(author, provider);
                if (at == null || body == null || comment.isAuthoredTextErased() || writer == null) {
                    leftOut++;
                    continue;
                }
                var thread = comment.getThread();
                if (thread != null && !Objects.equals(pull, thread.getPullRequest())) continue;
                var parent = comment.getInReplyTo();
                Long reply = parent != null
                                && Objects.equals(pull, parent.getPullRequest())
                                && parent.getProviderId().equals(pull.getProviderId())
                                && posted.inlineFeedback().contains(parent.getNativeId())
                        ? parent.getNativeId()
                        : null;
                discussion.add(new Inline(
                        comment.getNativeId(),
                        author.getLogin(),
                        same(author, pull.getAuthor()),
                        at,
                        comment.getUpdatedAt(),
                        body,
                        thread == null ? null : thread.getNodeId(),
                        thread == null ? null : thread.getState(),
                        thread == null ? null : thread.getResolvedAt(),
                        comment.getOutdated(),
                        position(comment, kind),
                        reply,
                        writer));
            }
            if (leftOut > 0) discussionGaps.add(withheld(leftOut, "line comment"));
            leftOut = 0;
            List<Comment> stored = new ArrayList<>();
            for (var comment : generalComments
                    .findRecentByIssueIdWithAuthor(pull.getId(), Pageable.unpaged())
                    .reversed()) {
                if (posted.general().contains(comment.getNativeId()) || ReviewCommand.matches(comment.getBody()))
                    continue;
                var at = comment.getCreatedAt();
                var body = comment.getBody();
                var author = comment.getAuthor();
                var writer = admit(author, provider);
                if (at == null || body == null || comment.isAuthoredTextErased() || writer == null) {
                    leftOut++;
                    continue;
                }
                stored.add(new Comment(
                        comment.getNativeId(),
                        author.getLogin(),
                        same(author, pull.getAuthor()),
                        at,
                        comment.getUpdatedAt(),
                        body,
                        writer));
            }
            if (leftOut > 0) discussionGaps.add(withheld(leftOut, "comment"));
            general = List.copyOf(stored);
        }
        return new Said(decisions, discussion, general, new Gaps(decisionGaps, discussionGaps), List.copyOf(related));
    }

    /** A person who declined, whose words were erased or whom the provider no longer names: the count tells no more. */
    static String withheld(int count, String noun) {
        return plural(count, noun) + " that Hephaestus may not read";
    }

    static String plural(int count, String noun) {
        return count + " " + noun + (count == 1 ? "" : "s");
    }

    private static String unread(IdentityProviderLookup.Provider provider, String limitation) {
        if (limitation.equals(ScmDiscussionSource.Outcome.INTERNAL_NOTE.name()))
            return "Internal notes that Hephaestus may not read";
        if (limitation.equals(ScmDiscussionSource.Outcome.NOTE_NOT_STORED.name()))
            return "Comments that Hephaestus could not store";
        return "Comments, reviews or review threads that "
                + provider.type().displayName()
                + " has not yet returned to Hephaestus";
    }

    /** A review without words can be only the holder of line comments. Leaving it out loses no decision. */
    private static boolean decides(PullRequestReview review) {
        var body = review.getBody();
        return review.getState() != PullRequestReview.State.COMMENTED || (body != null && !body.isBlank());
    }

    /** The items of {@code sources} under {@code parent} that this purpose may read, on the owner's connection. */
    public Map<Long, ItemRef> admitted(
            ItemRef owner, ItemKind kind, long parent, List<Long> sources, SourceUsePurpose purpose) {
        if (sources.isEmpty()) return Map.of();
        var requested = sources.stream()
                .map(id -> new ItemIndexService.Source(kind.value(), id, Objects.requireNonNull(owner.connectionId())))
                .toList();
        var ids = index.idsOfSources(owner.workspaceId(), requested);
        var refs = index.findAllIndexed(owner.workspaceId(), ids.keySet()).values().stream()
                .filter(row -> !row.removed())
                .map(ItemIndexService.IndexedItem::ref)
                .filter(ref -> Objects.equals(ref.parentId(), parent)
                        && Objects.equals(ref.connectionId(), owner.connectionId())
                        && Objects.equals(ref.sourceTool(), owner.sourceTool())
                        && kind.equals(ref.kind()))
                .toList();
        Map<Long, ItemRef> allowed = new HashMap<>();
        var checks = access.prepareChecks(refs, purpose, SourceReadAudience.PROCESSING);
        for (var ref : refs) {
            var check = checks.get(ref);
            if (check != null && check.getAsBoolean()) allowed.put(Objects.requireNonNull(ref.sourceId()), ref);
        }
        return allowed;
    }

    /** Null for a review that may not be read. */
    public @Nullable Decision decision(PullRequestReview review, IdentityProviderLookup.Provider provider) {
        boolean keepsCommit = provider.type().submitsReviews();
        var submitted = review.getSubmittedAt();
        var commit = review.getCommitId();
        var author = review.getAuthor();
        var pull = review.getPullRequest();
        var writer = admit(author, provider);
        if (submitted == null
                || (keepsCommit && (commit == null || commit.isBlank()))
                || author == null
                || review.isAuthoredTextErased()
                || review.getState() == PullRequestReview.State.PENDING
                || ReviewCommand.matches(review.getBody())
                || writer == null) return null;
        return new Decision(
                review.getNativeId(),
                author.getLogin(),
                author.getNativeId(),
                same(author, pull == null ? null : pull.getAuthor()),
                author.getType() == User.Type.BOT,
                submitted,
                commit,
                // An approval that changes in place is withdrawn there.
                !keepsCommit && review.getState() == PullRequestReview.State.DISMISSED
                        ? PullRequestReview.State.APPROVED
                        : review.getState(),
                review.isDismissed() || review.getState() == PullRequestReview.State.DISMISSED,
                review.getBody(),
                writer);
    }

    /** Null if one of them is not known, which is not the same as two people. */
    public static @Nullable Boolean same(@Nullable User one, @Nullable User other) {
        if (one == null || other == null) return null;
        return one.getNativeId().equals(other.getNativeId())
                && one.getProviderId().equals(other.getProviderId());
    }

    private @Nullable PersonIdentity admit(@Nullable User author, IdentityProviderLookup.Provider provider) {
        if (author == null || !consent.mayRead(author, provider)) return null;
        return new PersonIdentity(provider.id(), Long.toString(author.getNativeId()), null);
    }

    static @Nullable Position position(PullRequestReviewComment comment, IntegrationKind kind) {
        String revision = comment.reviewedRevision(kind);
        if (revision == null) return null;
        boolean original = revision.equals(comment.getOriginalCommitId());
        int line = original ? comment.getOriginalLine() : comment.getLine();
        Integer start = original ? comment.getOriginalStartLine() : comment.getStartLine();
        if (line <= 0 || (start != null && (start <= 0 || start > line))) return null;
        return new Position(
                comment.getPath(),
                revision,
                start,
                line,
                start == null ? null : comment.getStartSide(),
                comment.getSide());
    }
}
