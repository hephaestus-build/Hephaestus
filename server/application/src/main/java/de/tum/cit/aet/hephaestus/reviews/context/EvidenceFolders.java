package de.tum.cit.aet.hephaestus.reviews.context;

import de.tum.cit.aet.hephaestus.agentruns.gateway.WorkspaceBudgetExceededException;
import de.tum.cit.aet.hephaestus.agentruns.runtime.ProvenanceDigest;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJob;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Optional;
import java.util.UUID;
import org.apache.commons.io.FileUtils;

/**
 * The paths of the evidence folders under the jobs root: where an attempt's folder is, which relative paths stay
 * inside a folder, what may be staged into it and how, the digest check of a captured file, and the removal of a folder.
 */
final class EvidenceFolders {
    /** The most bytes that one evidence folder may hold. */
    private static final long WORKSPACE_BYTE_BUDGET = 512L * 1024 * 1024;

    private EvidenceFolders() {}

    static Path directory(Path jobsRoot, ReviewJob job) {
        return directory(jobsRoot, job.getWorkspaceId(), job.getId(), job.getAttempt(), job.getRunId());
    }

    static Path directory(Path jobsRoot, long workspaceId, UUID jobId, int attempt, UUID runId) {
        return jobsRoot.resolve(Long.toString(workspaceId))
                .resolve(jobId.toString())
                .resolve(attempt + "-"
                        + ProvenanceDigest.sha256Hex(runId.toString().getBytes(StandardCharsets.UTF_8)));
    }

    static Path safePath(Path root, String path) {
        Path relative = Path.of(path);
        if (relative.isAbsolute()
                || !relative.normalize().equals(relative)
                || path.isBlank()
                || path.contains("\\")
                || relative.startsWith("..")) {
            throw new IllegalArgumentException("Unsafe evidence path: " + path);
        }
        Path resolved = root.resolve(relative).normalize();
        if (!resolved.startsWith(root) || resolved.equals(root))
            throw new IllegalArgumentException("Unsafe evidence path");
        return resolved;
    }

    static void delete(Path root) {
        try {
            FileUtils.deleteDirectory(root.toFile());
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }

    private static void checkBudget(long bytes) {
        long budget = WORKSPACE_BYTE_BUDGET;
        if (bytes > budget) {
            throw new WorkspaceBudgetExceededException(bytes, budget);
        }
    }

    /** The first bytes of a file, up to the limit. Empty if the path is not a regular file, such as a link. */
    static Optional<byte[]> readRegularFile(Path file, int maxBytes) throws IOException {
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) return Optional.empty();
        try (var stream = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) {
            return Optional.of(stream.readNBytes(maxBytes));
        }
    }
}
