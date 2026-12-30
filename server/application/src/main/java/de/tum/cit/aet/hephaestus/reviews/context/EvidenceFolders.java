package de.tum.cit.aet.hephaestus.reviews.context;

import de.tum.cit.aet.hephaestus.agentruns.gateway.WorkspaceBudgetExceededException;
import de.tum.cit.aet.hephaestus.agentruns.runtime.ProvenanceDigest;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJob;
import de.tum.cit.aet.hephaestus.reviews.job.SandboxGatewaySessions;
import de.tum.cit.aet.hephaestus.work.context.PreparedEvidence;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.spi.CheckoutUnverifiedException;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.PosixFilePermission;
import java.util.EnumSet;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.apache.commons.io.FileUtils;
import org.apache.commons.io.input.BoundedInputStream;
import org.jspecify.annotations.Nullable;

/**
 * The paths of the evidence folders under the jobs root: where an attempt's folder is, which relative paths stay
 * inside a folder, what may be staged into it and how, the digest check of a captured file, and the removal of a folder.
 */
final class EvidenceFolders {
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

    static RecordedManifest readManifest(Path file, String digest, Set<String> paths, @Nullable SourceKind change) {
        return readManifest(file, digest, paths, change, SandboxGatewaySessions.WORKSPACE_BYTE_BUDGET);
    }

    @SuppressWarnings("PMD.PreserveStackTrace") // File errors can reveal paths of the captured work.
    static RecordedManifest readManifest(
            Path file, String digest, Set<String> paths, @Nullable SourceKind change, long limit) {
        if (Files.isDirectory(file, LinkOption.NOFOLLOW_LINKS)) throw RecordedManifest.invalid();
        try (var input = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) {
            if (Files.size(file) > limit) throw RecordedManifest.invalid();
            // The file can grow after the size check. Read at most one extra byte to distinguish that from EOF.
            var bounded = BoundedInputStream.builder()
                    .setInputStream(input)
                    .setMaxCount(limit + 1)
                    .get();
            var index = RecordedManifest.read(bounded, digest, paths, change);
            if (bounded.getCount() > limit) throw RecordedManifest.invalid();
            return index;
        } catch (NoSuchFileException missing) {
            throw new CheckoutUnverifiedException(
                    CheckoutUnverifiedException.Reason.UNAVAILABLE, "The recorded manifest is missing");
        } catch (IOException failure) {
            if (Files.isSymbolicLink(file)) throw RecordedManifest.invalid();
            throw new UncheckedIOException(failure);
        }
    }

    static void requireDigest(String expected, String actual) {
        if (!expected.equals(actual)) throw new IllegalStateException("Captured evidence digest mismatch");
    }

    static void delete(Path root) {
        try {
            FileUtils.deleteDirectory(root.toFile());
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }

    /** Refuses inputs that do not fit in a sandbox's workspace. */
    static void requireBudget(PreparedEvidence inputs) {
        long bytes = 0;
        try {
            for (byte[] value : inputs.files().values()) bytes = Math.addExact(bytes, value.length);
            for (var directory : inputs.directories()) {
                try (var entries = Files.walk(directory.source())) {
                    var files = entries.filter(path -> Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS))
                            .iterator();
                    while (files.hasNext()) {
                        bytes = Math.addExact(bytes, Files.size(files.next()));
                        checkBudget(bytes);
                    }
                }
            }
            for (var entry : inputs.filesOnDisk().entrySet()) {
                if (inputs.directories().stream()
                        .noneMatch(directory -> entry.getKey().startsWith(directory.target()))) {
                    bytes = Math.addExact(bytes, Files.size(entry.getValue()));
                    checkBudget(bytes);
                }
            }
            checkBudget(bytes);
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }

    private static void checkBudget(long bytes) {
        long budget = SandboxGatewaySessions.WORKSPACE_BYTE_BUDGET;
        if (bytes > budget) {
            throw new WorkspaceBudgetExceededException(bytes, budget);
        }
    }

    static void copyDirectory(Path source, Path target) throws IOException {
        if (!Files.isDirectory(source, LinkOption.NOFOLLOW_LINKS) || Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
            throw new IllegalArgumentException("Invalid or overlapping prepared directory");
        }
        Files.walkFileTree(source, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult preVisitDirectory(Path directory, BasicFileAttributes attributes)
                    throws IOException {
                Files.createDirectories(target.resolve(source.relativize(directory)));
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) throws IOException {
                if (!attributes.isRegularFile())
                    throw new IllegalArgumentException("Prepared directory contains a non-regular file");
                Path destination = target.resolve(source.relativize(file));
                Files.copy(file, destination);
                makeReadOnly(destination, file);
                return FileVisitResult.CONTINUE;
            }
        });
    }

    static void makeReadOnly(Path target, Path source) throws IOException {
        var permissions = EnumSet.of(
                PosixFilePermission.OWNER_READ, PosixFilePermission.GROUP_READ, PosixFilePermission.OTHERS_READ);
        if (Files.isExecutable(source)) {
            permissions.add(PosixFilePermission.OWNER_EXECUTE);
            permissions.add(PosixFilePermission.GROUP_EXECUTE);
            permissions.add(PosixFilePermission.OTHERS_EXECUTE);
        }
        Files.setPosixFilePermissions(target, permissions);
    }

    /** The first bytes of a file, up to the limit. Empty if the path is not a regular file, such as a link. */
    static Optional<byte[]> readRegularFile(Path file, int maxBytes) throws IOException {
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) return Optional.empty();
        try (var stream = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) {
            return Optional.of(stream.readNBytes(maxBytes));
        }
    }
}
