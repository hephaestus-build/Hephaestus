package de.tum.cit.aet.hephaestus.work.spi;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AiChoice;
import de.tum.cit.aet.hephaestus.work.chat.item.ThreadEvents;
import de.tum.cit.aet.hephaestus.work.chat.item.ThreadProjection.ThreadReadability;
import de.tum.cit.aet.hephaestus.work.docs.item.DocumentEvents;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemEvents;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/**
 * Current read permission. Stores may stop loading at the first refusal. A check of part of the facts can only
 * refuse. Only {@link #decide} can allow a read, after it checks the complete facts again.
 */
public final class ItemReadRule {
    private ItemReadRule() {}

    public sealed interface Decision {
        default boolean allowed() {
            return this == Allowed.YES;
        }
    }

    private enum Allowed implements Decision {
        YES
    }

    public enum Refusal implements Decision {
        UNKNOWN_KIND,
        WRONG_ITEM,
        UNAVAILABLE,
        REMOVED,
        NO_ACCESS,
        WRONG_PARENT,
        IDENTITY_CONFLICT,
        MISSING_ACCOUNT,
        INACTIVE_ACCOUNT,
        NO_AI,
        WRONG_USE,
        NO_VISIBLE_TURNS
    }

    /** The external kind stays open. Each kind here needs a shape and a case for its facts. */
    public enum Kind {
        REPOSITORY(ScmItemEvents.REPOSITORY),
        FILE(ScmItemEvents.FILE),
        ISSUE(ScmItemEvents.ISSUE),
        PULL_REQUEST(ScmItemEvents.PULL_REQUEST),
        REVIEW(ScmItemEvents.PULL_REQUEST_REVIEW),
        DOCUMENT(DocumentEvents.DOCUMENT),
        THREAD(ThreadEvents.THREAD),
        BOARD(new ItemKind(ItemKind.CAPTURED_BOARD));

        private final String key;

        Kind(ItemKind key) {
            this.key = key.value();
        }

        public static Optional<Kind> of(ItemKind key) {
            for (Kind kind : values()) if (kind.key.equals(key.value())) return Optional.of(kind);
            return Optional.empty();
        }
    }

    public sealed interface Facts {}

    /** A required lookup returned no fact. An empty list of writers, for example, is a different result. */
    public enum Missing implements Facts {
        UNAVAILABLE
    }

    public static Decision decide(Facts facts) {
        Optional<Refusal> refusal = switch (facts) {
            case Missing _ -> Optional.of(Refusal.UNAVAILABLE);
            case Repository repository -> repositoryRefusal(repository);
            case File file ->
                shape(file.item(), Kind.FILE)
                        .or(() -> parentRefusal(
                                file.item(), file.repository().source().item()))
                        .or(() -> repositoryRefusal(file.repository()));
            case Work work -> workRefusal(work.row()).or(() -> writerRefusal(work.writers()));
            case Review review -> reviewRefusal(review.row()).or(() -> writerRefusal(review.reviewers()));
            case Document document -> documentRefusal(document);
            case ProjectedThread thread ->
                threadRefusal(thread.source())
                        .or(() -> unless(thread.projection() == ThreadReadability.READABLE, Refusal.NO_VISIBLE_TURNS));
            case ThreadStanding thread ->
                threadRefusal(thread.source())
                        .or(() -> liveRefusal(thread.live()))
                        .or(() -> unless(thread.visible() == thread.live(), Refusal.NO_VISIBLE_TURNS));
            case Board board ->
                boardRefusal(board.item(), board.purpose())
                        .or(() -> unless(
                                board.standingKinds()
                                        .contains(board.item().kind().value()),
                                Refusal.UNAVAILABLE));
            case PublicRead read -> unless(proof(read.monitor()) == Proof.PUBLIC, Refusal.NO_ACCESS);
            case NamedRead read -> namedRefusal(read);
        };
        return refusal.<Decision>map(reason -> reason).orElse(Allowed.YES);
    }

    private static Optional<Refusal> unless(boolean condition, Refusal reason) {
        return condition ? Optional.empty() : Optional.of(reason);
    }

    public static Optional<Refusal> shape(ItemRef item, Kind expected) {
        var kind = Kind.of(item.kind());
        if (kind.isEmpty()) return Optional.of(Refusal.UNKNOWN_KIND);
        if (kind.get() != expected) return Optional.of(Refusal.WRONG_ITEM);
        return unless(
                switch (expected) {
                    case REPOSITORY, BOARD -> item.sourceId() != null && item.parentId() == null;
                    case FILE -> item.path() != null;
                    case ISSUE, PULL_REQUEST, REVIEW, DOCUMENT, THREAD -> item.sourceId() != null;
                },
                Refusal.WRONG_ITEM);
    }

    /** A reference from the current workspace index. Paths have no source id to suppress. */
    public record Indexed(ItemRef item, boolean suppressed) {}

    public record Repository(Indexed source, boolean authorized) implements Facts {}

    public record File(ItemRef item, Repository repository) implements Facts {}

    public record WorkRow(
            Indexed source,
            Repository repository,
            boolean deleted,
            @Nullable Long repositoryId) {}

    public record Work(WorkRow row, Writers writers) implements Facts {}

    /** A review needs the current pull request, but only the reviewer wrote the review. */
    public record ReviewRow(
            Indexed source, WorkRow pullRequest, @Nullable Long pullRequestId) {}

    public record Review(ReviewRow row, Writers reviewers) implements Facts {}

    public static Optional<Refusal> sourceRefusal(Indexed source, Kind kind) {
        if (source.suppressed()) return Optional.of(Refusal.REMOVED);
        return shape(source.item(), kind);
    }

    private static Optional<Refusal> parentRefusal(ItemRef child, ItemRef parent) {
        return unless(
                child.workspaceId() == parent.workspaceId()
                        && child.parentId() != null
                        && child.parentId() == parent.itemId(),
                Refusal.WRONG_PARENT);
    }

    private static Optional<Refusal> repositoryRefusal(Repository repository) {
        return sourceRefusal(repository.source(), Kind.REPOSITORY)
                .or(() -> unless(repository.authorized(), Refusal.NO_ACCESS));
    }

    public static Optional<Refusal> workRefusal(WorkRow row) {
        Kind kind = row.source().item().kind().equals(ScmItemEvents.ISSUE) ? Kind.ISSUE : Kind.PULL_REQUEST;
        return sourceRefusal(row.source(), kind)
                .or(() -> parentRefusal(
                        row.source().item(), row.repository().source().item()))
                .or(() -> repositoryRefusal(row.repository()))
                .or(() -> unless(!row.deleted(), Refusal.REMOVED))
                .or(() -> unless(
                        row.repositoryId() != null
                                && row.repositoryId()
                                        .equals(row.repository().source().item().sourceId()),
                        Refusal.WRONG_PARENT));
    }

    public static Optional<Refusal> reviewRefusal(ReviewRow row) {
        ItemRef parent = row.pullRequest().source().item();
        return sourceRefusal(row.source(), Kind.REVIEW)
                .or(() -> parentRefusal(row.source().item(), parent))
                .or(() -> shape(parent, Kind.PULL_REQUEST))
                .or(() -> workRefusal(row.pullRequest()))
                .or(() -> unless(
                        row.pullRequestId() != null && row.pullRequestId().equals(parent.sourceId()),
                        Refusal.WRONG_PARENT));
    }

    public sealed interface Writer {}

    public enum Identity implements Writer {
        REMOVED,
        CONFLICT,
        UNLINKED,
        MISSING_ACCOUNT
    }
    /** A person who has made no choice has no restriction from that choice. */
    public record Profile(Account.Status status, @Nullable AiChoice choice) implements Writer {}

    public record Writers(SourceReadAudience audience, int expected, List<Writer> people) {
        public Writers {
            people = List.copyOf(people);
        }
    }

    private static Optional<Refusal> writerRefusal(Writers writers) {
        for (Writer person : writers.people()) {
            var refusal = writerRefusal(person, writers.audience());
            if (refusal.isPresent()) return refusal;
        }
        return unless(writers.people().size() == writers.expected(), Refusal.UNAVAILABLE);
    }

    public static Optional<Refusal> writerRefusal(Writer person, SourceReadAudience audience) {
        return switch (person) {
            case Identity identity ->
                switch (identity) {
                    case REMOVED -> Optional.of(Refusal.REMOVED);
                    case CONFLICT -> Optional.of(Refusal.IDENTITY_CONFLICT);
                    case MISSING_ACCOUNT -> Optional.of(Refusal.MISSING_ACCOUNT);
                    case UNLINKED -> Optional.empty();
                };
            case Profile profile ->
                choiceRefusal(profile.choice(), audience)
                        .or(() -> unless(
                                profile.status() == Account.Status.ACTIVE
                                        || profile.status() == Account.Status.UNCLAIMED,
                                Refusal.INACTIVE_ACCOUNT));
        };
    }

    public static Optional<Refusal> choiceRefusal(@Nullable AiChoice choice, SourceReadAudience audience) {
        return switch (audience) {
            case PROCESSING -> unless(choice != AiChoice.NO_AI, Refusal.NO_AI);
            case HUMAN_RECORDED_STANDING -> Optional.empty();
        };
    }

    /** A stored document header with a known provider. Attribution uses it even when the connection is inactive. */
    public record Header(long workspaceId, long documentId, long storedWorkspaceId, long storedDocumentId) {}

    public record DocumentSource(Header header, @Nullable String serverUrl, boolean active, boolean originAllowed) {}
    /** Other addresses contribute only their AI choice. An absent profile there has no choice. */
    public record DocumentWriter(Writer primary, int otherAddresses, List<Optional<AiChoice>> choices) {
        public DocumentWriter {
            choices = List.copyOf(choices);
        }
    }
    /** Processing and recorded standings. Neither asks for a particular member's access to the collection. */
    public record Document(
            DocumentSource source, SourceReadAudience audience, int expected, List<DocumentWriter> people)
            implements Facts {
        public Document {
            people = List.copyOf(people);
        }
    }

    public static Optional<Refusal> headerRefusal(Header header) {
        return unless(
                header.workspaceId() == header.storedWorkspaceId() && header.documentId() == header.storedDocumentId(),
                Refusal.WRONG_ITEM);
    }

    public static Optional<Refusal> serverRefusal(@Nullable String url) {
        return unless(url != null && !url.isBlank(), Refusal.UNAVAILABLE);
    }

    public static Optional<Refusal> connectionRefusal(DocumentSource source) {
        return headerRefusal(source.header())
                .or(() -> serverRefusal(source.serverUrl()))
                .or(() -> unless(source.active() && source.originAllowed(), Refusal.NO_ACCESS));
    }

    private static Optional<Refusal> documentRefusal(Document document) {
        var connection = connectionRefusal(document.source());
        if (connection.isPresent()) return connection;
        for (DocumentWriter writer : document.people()) {
            var refusal = writerRefusal(writer.primary(), document.audience());
            if (refusal.isPresent()) return refusal;
            if (document.audience() == SourceReadAudience.PROCESSING) {
                for (var choice : writer.choices()) {
                    var other = choiceRefusal(choice.orElse(null), document.audience());
                    if (other.isPresent()) return other;
                }
                if (writer.choices().size() != writer.otherAddresses()) return Optional.of(Refusal.UNAVAILABLE);
            }
        }
        return unless(document.people().size() == document.expected(), Refusal.UNAVAILABLE);
    }

    /** A consented candidate and the team of the active connection. */
    public record ThreadSource(ItemRef item, String connectedTeam, String threadTeam) {}

    public record ProjectedThread(ThreadSource source, ThreadReadability projection) implements Facts {}

    public record ThreadStanding(ThreadSource source, long live, long visible) implements Facts {}

    public static Optional<Refusal> teamRefusal(String connectedTeam) {
        return unless(!connectedTeam.isBlank(), Refusal.NO_ACCESS);
    }

    public static Optional<Refusal> threadRefusal(ThreadSource source) {
        return shape(source.item(), Kind.THREAD)
                .or(() -> teamRefusal(source.connectedTeam()))
                .or(() -> unless(source.connectedTeam().equals(source.threadTeam()), Refusal.NO_ACCESS));
    }

    public static Optional<Refusal> liveRefusal(long live) {
        return unless(live > 0, Refusal.NO_VISIBLE_TURNS);
    }

    public record Board(ItemRef item, SourceUsePurpose purpose, Set<String> standingKinds) implements Facts {
        public Board {
            standingKinds = Set.copyOf(standingKinds);
        }
    }

    public static Optional<Refusal> boardRefusal(ItemRef item, SourceUsePurpose purpose) {
        return switch (purpose) {
            case AUTOMATED_PRACTICE_REVIEW, PRACTICE_FEEDBACK_DELIVERY -> shape(item, Kind.BOARD);
            case CONVERSATIONAL_MENTORING, OPERATOR_EVIDENCE_REVIEW -> Optional.of(Refusal.WRONG_USE);
        };
    }

    /** A workspace repository with an available monitor for its native id. */
    public record Monitor(
            long providerId,
            boolean publicOnProvider,
            boolean confirmedPublic,
            boolean privateOnProvider,
            @Nullable Instant listedAt,
            Instant oldest,
            Instant now) {}

    public enum Proof {
        PUBLIC,
        LISTED_READERS,
        STORED_COLLABORATORS,
        NONE
    }

    /** Select the query. A private listing also knows readers that the collaborator mirror does not store. */
    public static Proof proof(Monitor monitor) {
        if (monitor.publicOnProvider() && monitor.confirmedPublic()) return Proof.PUBLIC;
        if (monitor.privateOnProvider()) return Proof.LISTED_READERS;
        var listed = monitor.listedAt();
        return listed != null && listed.isAfter(monitor.oldest()) && !listed.isAfter(monitor.now())
                ? Proof.STORED_COLLABORATORS
                : Proof.NONE;
    }

    public record PublicRead(Monitor monitor) implements Facts {}

    public record Readers(long providerId, Set<Long> accounts, Set<Long> linked, boolean hasReadingRoles) {
        public Readers {
            accounts = Set.copyOf(accounts);
            linked = Set.copyOf(linked);
        }
    }

    public record NamedRead(Monitor monitor, Readers readers, Proof listing, boolean includesAll) implements Facts {}

    public static Optional<Long> nativeUser(String teamId, String userKey) {
        if (!teamId.isEmpty()) return Optional.empty();
        try {
            return Optional.of(Long.parseLong(userKey));
        } catch (NumberFormatException _) {
            return Optional.empty();
        }
    }

    public static Optional<Refusal> linkRefusal(Set<Long> accounts, Set<Long> linked) {
        return unless(!accounts.isEmpty() && linked.containsAll(accounts), Refusal.NO_ACCESS);
    }

    public static Optional<Refusal> readerRefusal(Readers readers) {
        return linkRefusal(readers.accounts(), readers.linked())
                .or(() -> unless(readers.hasReadingRoles(), Refusal.NO_ACCESS));
    }

    private static Optional<Refusal> namedRefusal(NamedRead read) {
        return readerRefusal(read.readers())
                .or(() -> unless(
                        read.monitor().providerId() == read.readers().providerId()
                                && (read.listing() == Proof.LISTED_READERS
                                        || read.listing() == Proof.STORED_COLLABORATORS)
                                && proof(read.monitor()) == read.listing()
                                && read.includesAll(),
                        Refusal.NO_ACCESS));
    }
}
