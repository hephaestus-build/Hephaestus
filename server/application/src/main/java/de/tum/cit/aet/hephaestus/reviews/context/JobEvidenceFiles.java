package de.tum.cit.aet.hephaestus.reviews.context;

import static de.tum.cit.aet.hephaestus.reviews.context.EvidenceFolders.directory;

import de.tum.cit.aet.hephaestus.agentruns.runtime.ProvenanceDigest;
import de.tum.cit.aet.hephaestus.reviews.adapter.EvidenceFolderPersonDataCatalog;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobRepository;
import de.tum.cit.aet.hephaestus.work.evidence.capture.EvidenceDirectory;
import de.tum.cit.aet.hephaestus.work.fabric.FabricLayout;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Component;

@Component
@NamedInterface(name = "evidence", propagate = false)
public class JobEvidenceFiles {
    private static final Logger log = LoggerFactory.getLogger(JobEvidenceFiles.class);

    /** The most bytes of a checkout that a search proof reads: {@code PROOF_BYTES} in {@code pi-verified-search.ts}. */
    static final long SEARCH_PROOF_BYTES = 512L * 1024 * 1024;

    /** The capture's checkout digest of each staged directory, by its target ({@link #checkoutDigests}). */
    public static final String CHECKOUTS = "checkouts";

    /** How long an attempt's debug transcript stays for next-day investigation. */
    public static final Duration TRACE_RETENTION = Duration.ofHours(24);

    /** How long after its capture a later attempt may start from a copy, when no occasion record ends it earlier. */
    static final Duration COPY_RETENTION = Duration.ofHours(24);

    private final AttemptFolderSweep sweep;

    public JobEvidenceFiles(
            FabricLayout layout, ReviewJobRepository jobs, Clock clock, EvidenceFolderPersonDataCatalog personCopies) {
        this.sweep = new AttemptFolderSweep(layout, jobs, clock, personCopies);
    }

    /**
     * The checkout digest of each staged directory, by its target, for the capture to record before the sandbox
     * starts. It is the digest that the agent's search server computes over the bytes it searched ({@code
     * checkoutDigest} in {@code pi-search-worker.ts}): the SHA-256 of one line {@code <path>\0<SHA-256 of the
     * file>\n} for each regular file outside {@code .git}, in the byte order of the paths. A later copy of the checkout
     * is accepted only when its digest equals the recorded one. A directory with more bytes than a search proof reads
     * gets none.
     */
    public static Map<String, String> checkoutDigests(List<EvidenceDirectory> directories) {
        var digests = new TreeMap<String, String>();
        for (EvidenceDirectory directory : directories)
            checkoutDigest(directory.source(), SEARCH_PROOF_BYTES)
                    .ifPresent(digest -> digests.put(directory.target(), digest));
        return digests;
    }

    static Optional<String> checkoutDigest(Path checkout, long maxBytes) {
        var digests = new TreeMap<byte[], String>(Arrays::compareUnsigned);
        var walk = new SimpleFileVisitor<Path>() {
            long bytes;

            @Override
            public FileVisitResult preVisitDirectory(Path directory, BasicFileAttributes attributes) {
                return !directory.equals(checkout) && ".git".equals(String.valueOf(directory.getFileName()))
                        ? FileVisitResult.SKIP_SUBTREE
                        : FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) throws IOException {
                if (!attributes.isRegularFile()) return FileVisitResult.CONTINUE;
                bytes += attributes.size();
                if (bytes > maxBytes) return FileVisitResult.TERMINATE;
                String path = checkout.relativize(file).toString();
                try (var input = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) {
                    digests.put(path.getBytes(StandardCharsets.UTF_8), ProvenanceDigest.sha256Hex(input));
                }
                return FileVisitResult.CONTINUE;
            }
        };
        try {
            if (!Files.isDirectory(checkout, LinkOption.NOFOLLOW_LINKS)) return Optional.empty();
            Files.walkFileTree(checkout, walk);
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
        if (walk.bytes > maxBytes) return Optional.empty();
        MessageDigest digest = ProvenanceDigest.sha256();
        digests.forEach((path, sha) -> {
            digest.update(path);
            digest.update((byte) 0);
            digest.update(sha.getBytes(StandardCharsets.US_ASCII));
            digest.update((byte) '\n');
        });
        return Optional.of(ProvenanceDigest.hex(digest));
    }

    public void cleanAfterRestart() {
        cleanEndedAttempts();
    }

    /** See {@link AttemptFolderSweep#cleanEndedAttempts}. */
    public int cleanEndedAttempts() {
        return sweep.cleanEndedAttempts();
    }
}
