package de.tum.cit.aet.hephaestus.work.spi;

import de.tum.cit.aet.hephaestus.work.evidence.SourceOperations.Access;
import de.tum.cit.aet.hephaestus.work.evidence.SourceOperations.Section;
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
         * Called outside transactions so a reader can check live access before opening the pinned occurrence.
         * Read only the permitted fields. Include omissions on partial sections.
         */
        List<Section> read(Access access, ItemSnapshot pinned);
    }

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
