package de.tum.cit.aet.hephaestus.work.spi;

import de.tum.cit.aet.hephaestus.work.evidence.SourceOperations.Access;
import de.tum.cit.aet.hephaestus.work.evidence.SourceOperations.Files;
import de.tum.cit.aet.hephaestus.work.evidence.SourceOperations.Section;
import de.tum.cit.aet.hephaestus.work.evidence.SourceOperations.Tree;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/** The tool's existing manifest supplies its readers for observed or submitted kinds. */
public interface SourceOperationManifest extends IntegrationManifest {
    Optional<Reader> reader(ItemKind kind);

    interface Reader {
        /**
         * Prove the current selection, audience, consent and field permissions for this exact revision. Return
         * empty if any proof is missing. This check also runs on retained evidence, under a lock. Use local facts only.
         */
        Optional<Proof> authorize(Access access, ItemRef item, String revision);

        /**
         * What this person's access to the work rests on, whatever its version is now. Empty if the person cannot read
         * the work, or if the tool keeps no copy that outlives a change of the work. Use local facts only.
         */
        default Optional<Standing> standing(Access access, ItemRef item) {
            return Optional.empty();
        }

        /**
         * Fetches from the provider what the mirror lacks for this pin. Called once before the read, outside transactions
         * and only after access was proven. A failed fetch leaves the gap for {@link #read} to name.
         *
         * @return whether the mirror may have changed, so access and content need a new proof
         */
        default boolean prepare(Access access, ItemSnapshot pinned) {
            return false;
        }

        /**
         * Called outside transactions so a reader can check live access before opening the pinned occurrence.
         * Read only the permitted fields. Each omission of a partial section names
         * what is missing in words that a reader understands.
         */
        List<Section> read(Access access, ItemSnapshot pinned);

        /** The files of a {@link Tree} that {@link #read} returned for this revision. Called outside transactions. */
        default Optional<Files> files(Access access, ItemRef item, String revision, Tree tree) {
            return Optional.empty();
        }
    }

    /**
     * @param expiresAt when the access must be confirmed again
     * @param key opaque. It changes when the connection, the selection or the consent starts anew. It stays when the
     *     work changes or the connection renews its token
     */
    record Standing(Instant expiresAt, String key) {}

    /**
     * Supply the earliest expiry, stable opaque dependencies for the origin, generation, occurrence and every
     * independent grant, and all contributor and owner accounts. A new consent epoch changes the dependency.
     */
    record Proof(
            Instant expiresAt,
            List<String> dependencies,
            List<Long> accounts,
            @Nullable String content) {
        /** Without a viewer-independent digest of all admitted material, evidence stays with the original reader. */
        public Proof(Instant expiresAt, List<String> dependencies, List<Long> accounts) {
            this(expiresAt, dependencies, accounts, null);
        }

        public Proof {
            dependencies = List.copyOf(dependencies);
            accounts = List.copyOf(accounts);
        }
    }
}
