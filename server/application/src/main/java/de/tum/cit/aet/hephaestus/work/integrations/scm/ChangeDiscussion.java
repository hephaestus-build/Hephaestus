package de.tum.cit.aet.hephaestus.work.integrations.scm;

import com.fasterxml.jackson.annotation.JsonIgnore;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.evidence.ClasspathSourceCatalogRegistry;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.PullRequestContentSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.ReviewThreadContentSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.ScmDiscussionSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmCaptureConsent;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemSourceAccess;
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
import org.springframework.stereotype.Component;

/** All that people said on a pull request, as one purpose may read it, and what the mirror does not hold of it. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ChangeDiscussion {
    private final DeliveredPullRequestCommentLookup deliveries;
    private final ItemIndexService index;
    private final ScmItemSourceAccess access;
    private final ScmCaptureConsent consent;
    private final ClasspathSourceCatalogRegistry catalog;

    /**
     * What a tool stores of the discussion of one change. Each list is oldest first. This class asks only for a list
     * that the purpose permits, and applies every rule on what may be read.
     */
    public interface Stored {
        long changeId();

        /** Why the tool's copy of the discussion is not whole, or null if it is. */
        @Nullable
        String limitation();

        List<StoredReview> reviews();

        List<StoredLineComment> lineComments();

        List<Words> comments();
    }

    /** @param erased whether an erasure removed the text */
    public record Words(
            long nativeId,
            @Nullable User author,
            @Nullable Instant at,
            @Nullable Instant updatedAt,
            @Nullable String body,
            boolean erased) {}

    /** @param id the source id of its item, or null for a decision that the tool keeps only on the change */
    public record StoredReview(
            @Nullable Long id, Words words, @Nullable String commit, ReviewState state, boolean dismissed) {}

    /** @param answers the comment on the same change that it answers */
    public record StoredLineComment(
            Words words,
            @Nullable String thread,
            @Nullable ThreadState resolution,
            @Nullable Boolean outdated,
            @Nullable Position position,
            @Nullable Long answers) {}

    public enum ReviewState {
        COMMENTED,
        APPROVED,
        CHANGES_REQUESTED,
        PENDING,
        DISMISSED,
        UNKNOWN,
    }

    public enum ThreadState {
        RESOLVED,
        UNRESOLVED,
    }

    public enum Side {
        LEFT,
        RIGHT,
        UNKNOWN,
    }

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

    /** A comment on the pull request itself, on no line. */
    public record Comment(
            long nativeId,
            String author,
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

    public record Decision(
            long nativeId,
            String author,
            long authorId,
            Instant submittedAt,
            @Nullable String commitId,
            ReviewState state,
            boolean dismissed,
            @Nullable String body,
            @JsonIgnore PersonIdentity writer) {}

    public record Position(
            String path,
            String commit,
            @Nullable Integer startLine,
            @Nullable Integer line,
            @Nullable Side startSide,
            @Nullable Side side) {
        /** Null for a comment that names no commit or no possible range of lines. */
        public static @Nullable Position of(
                String path,
                @Nullable String commit,
                @Nullable Integer start,
                int line,
                @Nullable Side startSide,
                @Nullable Side side) {
            if (commit == null || commit.isBlank()) return null;
            if (line <= 0 || (start != null && (start <= 0 || start > line))) return null;
            return new Position(path, commit, start, line, start == null ? null : startSide, side);
        }
    }

    public record Inline(
            long nativeId,
            String author,
            Instant createdAt,
            @Nullable Instant updatedAt,
            String body,
            @Nullable String thread,
            @Nullable ThreadState resolution,
            @Nullable Boolean outdated,
            @Nullable Position position,
            @Nullable Long replyToFeedback,
            @JsonIgnore PersonIdentity writer)
            implements Entry {}

    /** The caller has admitted {@code item} and its connection for this purpose. */
    public Said read(ItemRef item, Stored stored, IdentityProviderLookup.Provider provider, SourceUsePurpose purpose) {
        var posted = deliveries.findForPullRequest(item.workspaceId(), stored.changeId(), ScmItemEvents.PULL_REQUEST);
        Set<Long> related = new LinkedHashSet<>();
        List<Decision> decisions = new ArrayList<>();
        List<String> decisionGaps = new ArrayList<>();
        List<String> discussionGaps = new ArrayList<>();
        // The provider's own paging set this mark. Without it the mirror can hold a part and look whole.
        var limitation = stored.limitation();
        if (limitation != null) {
            decisionGaps.add(unread(provider, limitation));
            discussionGaps.add(unread(provider, limitation));
        }
        if (catalog.isSourceUsePermitted(ReviewThreadContentSource.KIND, purpose)) {
            var recent = stored.reviews();
            var admitted = admitted(
                    item,
                    ScmItemEvents.PULL_REQUEST_REVIEW,
                    item.itemId(),
                    recent.stream()
                            .map(StoredReview::id)
                            .flatMap(Stream::ofNullable)
                            .toList(),
                    purpose);
            int leftOut = 0;
            int unchecked = 0;
            for (var review : recent) {
                if (posted.reviews().contains(review.words().nativeId())
                        || ReviewCommand.matches(review.words().body())) continue;
                // The caller admitted the change, and a decision without an item is a part of it.
                var target = review.id() == null ? item : admitted.get(review.id());
                Decision value = target == null ? null : decision(review, provider);
                if (target != null && value != null) {
                    decisions.add(value);
                    if (review.id() != null) related.add(target.itemId());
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
            for (var comment : stored.lineComments()) {
                var words = comment.words();
                if (posted.inline().contains(words.nativeId()) || ReviewCommand.matches(words.body())) continue;
                var at = words.at();
                var body = words.body();
                var author = words.author();
                var writer = admit(author, provider);
                if (at == null || body == null || words.erased() || author == null || writer == null) {
                    leftOut++;
                    continue;
                }
                var answers = comment.answers();
                discussion.add(new Inline(
                        words.nativeId(),
                        author.getLogin(),
                        at,
                        words.updatedAt(),
                        body,
                        comment.thread(),
                        comment.resolution(),
                        comment.outdated(),
                        comment.position(),
                        answers != null && posted.inlineFeedback().contains(answers) ? answers : null,
                        writer));
            }
            if (leftOut > 0) discussionGaps.add(withheld(leftOut, "line comment"));
            leftOut = 0;
            List<Comment> readable = new ArrayList<>();
            for (var words : stored.comments()) {
                if (posted.general().contains(words.nativeId()) || ReviewCommand.matches(words.body())) continue;
                var at = words.at();
                var body = words.body();
                var author = words.author();
                var writer = admit(author, provider);
                if (at == null || body == null || words.erased() || author == null || writer == null) {
                    leftOut++;
                    continue;
                }
                readable.add(new Comment(words.nativeId(), author.getLogin(), at, words.updatedAt(), body, writer));
            }
            if (leftOut > 0) discussionGaps.add(withheld(leftOut, "comment"));
            general = List.copyOf(readable);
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
    private static boolean decides(StoredReview review) {
        var body = review.words().body();
        return review.state() != ReviewState.COMMENTED || (body != null && !body.isBlank());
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
    public @Nullable Decision decision(StoredReview review, IdentityProviderLookup.Provider provider) {
        boolean keepsCommit = provider.type().submitsReviews();
        var words = review.words();
        var submitted = words.at();
        var commit = review.commit();
        var author = words.author();
        var writer = admit(author, provider);
        if (submitted == null
                || (keepsCommit && (commit == null || commit.isBlank()))
                || author == null
                || words.erased()
                || review.state() == ReviewState.PENDING
                || ReviewCommand.matches(words.body())
                || writer == null) return null;
        return new Decision(
                words.nativeId(),
                author.getLogin(),
                author.getNativeId(),
                submitted,
                commit,
                // An approval that changes in place is withdrawn there.
                !keepsCommit && review.state() == ReviewState.DISMISSED ? ReviewState.APPROVED : review.state(),
                review.dismissed() || review.state() == ReviewState.DISMISSED,
                words.body(),
                writer);
    }

    private @Nullable PersonIdentity admit(@Nullable User author, IdentityProviderLookup.Provider provider) {
        if (author == null || !consent.mayRead(author, provider)) return null;
        return new PersonIdentity(provider.id(), Long.toString(author.getNativeId()), null);
    }
}
