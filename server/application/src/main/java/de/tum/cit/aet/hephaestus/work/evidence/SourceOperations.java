package de.tum.cit.aet.hephaestus.work.evidence;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/** The Work adapter operations resolve the origin, authorize each field and identify all copied people. */
public interface SourceOperations {
    Optional<Snapshot> capture(Access access, String work, @Nullable String revision);

    boolean permits(Access access, String work, String revision, List<String> dependencies);

    /** The copy for a saved case. {@link #permitsCase} answers for it after the work changed. */
    Optional<Snapshot> captureCase(Access access, String work, String revision);

    /**
     * Whether the admin of a saved case may still use the copy that {@link #captureCase} took of an earlier version.
     * The admin can still read the work, and nobody in the copy left or changed their AI choice.
     *
     * @param accounts the accounts of the copy and of its admin
     */
    boolean permitsCase(Access access, String work, List<Long> accounts, List<String> dependencies);

    /** Check the original grant and the reader's access to all content in the same revision. */
    boolean permitsReader(
            Access original, long readerAccountId, String work, String revision, List<String> dependencies);

    /** The files that {@code tree} names, for a caller that has just passed {@link #permits} for the same work. */
    Optional<Files> files(Access access, String work, String revision, Tree tree);

    /** The caller authenticates these values independently of the request body. Zero denotes the system principal. */
    record Access(
            long workspaceId, long accountId, String ownerKind, String ownerId, long generation, String audience) {
        public Access {
            if (workspaceId <= 0
                    || accountId < 0
                    || generation <= 0
                    || audience.isBlank()
                    || ownerId.isBlank()
                    || !Set.of("review", "run", "personal", "case").contains(ownerKind)) {
                throw new IllegalArgumentException("Invalid evidence authority");
            }
        }

        public boolean automaticReview() {
            return accountId == 0
                    && (ownerKind.equals("review") || ownerKind.equals("run"))
                    && (audience.equals("PERSONAL") || audience.equals("OPERATIONAL"));
        }

        /**
         * Whether the account reads the work with its own rights. A conversation answers one person, and a saved case
         * serves an admin. A review serves the person it is about, or as a trial the admin who started it.
         */
        public boolean isForItsPerson() {
            return accountId > 0
                    && switch (ownerKind) {
                        case "personal" -> audience.equals("PERSONAL");
                        case "case" -> audience.equals("OPERATIONAL");
                        default -> audience.equals("PERSONAL") || audience.equals("OPERATIONAL");
                    };
        }
    }

    /** Dependencies include origin and selection. Expiry is the earliest limit of any copied source. */
    record Snapshot(
            String revision,
            Instant asOf,
            Instant expiresAt,
            List<String> dependencies,
            List<Long> accounts,
            List<Section> sections,
            String receipt) {
        public Snapshot {
            dependencies = List.copyOf(dependencies);
            accounts = List.copyOf(accounts);
            sections = List.copyOf(sections);
        }

        /** The same copy with other dependencies. */
        Snapshot dependingOn(List<String> keys) {
            return new Snapshot(revision, asOf, expiresAt, keys, accounts, sections, receipt);
        }
    }

    /**
     * Each omission names what is missing for a reader.
     *
     * @param tree the pinned files that complete this section, too many to copy into the evidence object. The entries
     *     are the ones among them that the change touches
     * @param unread the linked work that the change names and that could not be read. Only staff see it. No model and no
     *     runtime gets it, because it can say that work exists which the reader may not know. A copy of an earlier
     *     release has none
     */
    record Section(
            String scope,
            String status,
            List<Entry> entries,
            List<String> omissions,
            @Nullable Tree tree,
            @JsonInclude(JsonInclude.Include.NON_EMPTY) List<Unread> unread) {
        public Section(String scope, String status, List<Entry> entries, List<String> omissions) {
            this(scope, status, entries, omissions, null);
        }

        public Section(String scope, String status, List<Entry> entries, List<String> omissions, @Nullable Tree tree) {
            this(scope, status, entries, omissions, tree, List.of());
        }

        public Section {
            entries = List.copyOf(entries);
            omissions = List.copyOf(omissions);
            unread = List.copyOf(Objects.requireNonNullElse(unread, List.of()));
        }

        public Section withUnread(List<Unread> references) {
            return new Section(scope, status, entries, omissions, tree, references);
        }
    }

    /**
     * Work that a change names and that could not be read.
     *
     * @param reference the work as the tool writes it, such as {@code owner/repo#1}
     */
    record Unread(String reference, UnreadReason reason) {}

    /** Say {@code NOT_FOUND} only if the tool answered that. A copy that is missing in the server proves nothing. */
    enum UnreadReason {
        NO_ACCESS,
        NOT_FOUND,
        PROVIDER_ERROR,
        /** The server keeps no copies of repositories, and the read needs one. */
        REPOSITORIES_NOT_STORED
    }

    /** One immutable commit in the server's own copy of the repository. */
    record Tree(SourceKind kind, String revision) {}

    /** The files of a {@link Tree}. A copy that is gone throws. It never looks like an empty tree. */
    interface Files {
        /** Every path of the commit in order, also those whose text cannot be read. */
        List<TreeFile> list();

        /** The unchanged text, or null when the bytes are not UTF-8 text. */
        @Nullable
        String text(TreeFile file);
    }

    /**
     * One path of a {@link Tree}.
     *
     * @param object the identity of the content
     * @param holdsText false for a binary file, a symbolic link and a submodule: a text search misses nothing there
     * @param unreadable why the text cannot be read, or null
     */
    record TreeFile(
            String path,
            String object,
            long bytes,
            boolean holdsText,
            @Nullable String unreadable) {}

    /**
     * Source identifies this occurrence, including the side of a diff. Line numbers refer to the unchanged text.
     *
     * @param writers each person whom the source names for words in this text, also one without an account. Empty when
     *     the source names nobody. An erasure needs it, so it stays in the server: no model and no runtime gets it
     */
    record Entry(
            String source,
            String revision,
            String path,
            String text,
            @Nullable String author,
            @Nullable String base,
            @Nullable String index,
            List<String> symbols,
            SourceKind kind,
            @Nullable CitationSide side,
            List<PersonIdentity> writers) {
        public Entry {
            symbols = List.copyOf(symbols);
            writers = List.copyOf(writers);
        }
    }
}
