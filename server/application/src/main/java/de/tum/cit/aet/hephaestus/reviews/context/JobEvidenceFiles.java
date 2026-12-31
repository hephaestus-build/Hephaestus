package de.tum.cit.aet.hephaestus.reviews.context;

import de.tum.cit.aet.hephaestus.agentruns.runtime.ProvenanceDigest;
import de.tum.cit.aet.hephaestus.work.evidence.capture.EvidenceDirectory;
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
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import org.springframework.modulith.NamedInterface;

/** The digests of captured checkouts. */
@NamedInterface(name = "evidence", propagate = false)
public final class JobEvidenceFiles {
    /** The most bytes of a checkout that gets a digest. */
    static final long SEARCH_PROOF_BYTES = 512L * 1024 * 1024;

    private JobEvidenceFiles() {}

    /**
     * The checkout digest of each staged directory, by its target, for the capture to record. It is the SHA-256 of one
     * line {@code <path>\0<SHA-256 of the file>\n} for each regular file outside {@code .git}, in the byte order of
     * the paths. A later copy of the checkout is accepted only when its digest equals the recorded one. A directory
     * over {@link #SEARCH_PROOF_BYTES} gets none.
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
}
