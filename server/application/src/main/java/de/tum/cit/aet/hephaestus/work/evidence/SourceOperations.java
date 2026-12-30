package de.tum.cit.aet.hephaestus.work.evidence;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/** The Work adapter operations resolve the origin, authorize each field and identify all copied people. */
public interface SourceOperations {
    Optional<Snapshot> capture(Access access, String work, @Nullable String revision);

    boolean permits(Access access, String work, String revision, List<String> dependencies);

    /** Check the original grant and the reader's access to all content in the same revision. */
    boolean permitsReader(
            Access original, long readerAccountId, String work, String revision, List<String> dependencies);

    /** The caller authenticates these values independently of the request body. Zero denotes the system principal. */
    record Access(
            long workspaceId, long accountId, String ownerKind, String ownerId, long generation, String audience) {
        public Access {
            if (workspaceId <= 0
                    || accountId < 0
                    || generation <= 0
                    || audience.isBlank()
                    || ownerId.isBlank()
                    || !Set.of("review", "run", "mentor", "calibration").contains(ownerKind)) {
                throw new IllegalArgumentException("Invalid evidence authority");
            }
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
    }

    record Section(String scope, String status, List<Entry> entries, List<String> omissions) {
        public Section {
            entries = List.copyOf(entries);
            omissions = List.copyOf(omissions);
        }
    }

    /**
     * Source identifies this occurrence, including the side of a diff. Line numbers refer to the unchanged text.
     * The writers are for erasure: neither the runtime nor the model receives them.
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
