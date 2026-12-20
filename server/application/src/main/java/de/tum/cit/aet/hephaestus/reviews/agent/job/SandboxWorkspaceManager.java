package de.tum.cit.aet.hephaestus.reviews.agent.job;

import de.tum.cit.aet.hephaestus.agentruns.runtime.SandboxLayout;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.spi.SandboxException;
import de.tum.cit.aet.hephaestus.work.evidence.capture.EvidenceDirectory;
import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.SortedSet;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.zip.Deflater;
import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream;
import org.apache.commons.compress.compressors.gzip.GzipCompressorOutputStream;
import org.apache.commons.compress.compressors.gzip.GzipParameters;
import org.apache.commons.io.IOUtils;
import org.jspecify.annotations.Nullable;

/** Creates the trusted workspace archive streamed through the runtime gateway. */
public class SandboxWorkspaceManager {
    private static final int COPY_BUFFER_SIZE = 64 * 1024;

    public record InputArchive(Path path, long tarBytes) {}

    private static long copyFilePrefix(Path source, OutputStream out, long limit) throws IOException {
        try (InputStream in = Files.newInputStream(source, LinkOption.NOFOLLOW_LINKS)) {
            return IOUtils.copyLarge(in, out, 0, limit);
        }
    }

    public InputArchive createInputArchive(Path spool, Map<String, byte[]> files, Map<String, Path> filesOnDisk)
            throws IOException {
        return createInputArchive(spool, files, filesOnDisk, List.of());
    }

    public InputArchive createInputArchive(
            Path spool, Map<String, byte[]> files, Map<String, Path> filesOnDisk, List<EvidenceDirectory> directories)
            throws IOException {
        validateDirectories(directories);
        Files.createDirectories(spool);
        Path path = Files.createTempFile(spool, "workspace-", ".tar.gz");
        try {
            return new InputArchive(path, writeInputTar(path, files, filesOnDisk, directories));
        } catch (IOException | RuntimeException exception) {
            Files.deleteIfExists(path);
            throw exception;
        }
    }

    private long writeInputTar(
            Path archive, Map<String, byte[]> files, Map<String, Path> filesOnDisk, List<EvidenceDirectory> directories)
            throws IOException {
        var gzipParameters = new GzipParameters();
        gzipParameters.setModificationInstant(Instant.EPOCH);
        gzipParameters.setOS(GzipParameters.OS.UNKNOWN);
        gzipParameters.setCompressionLevel(Deflater.BEST_SPEED);
        try (OutputStream fileOut = new BufferedOutputStream(Files.newOutputStream(archive), COPY_BUFFER_SIZE);
                var gzip = new GzipCompressorOutputStream(fileOut, gzipParameters);
                var tar = new TarArchiveOutputStream(gzip)) {
            tar.setLongFileMode(TarArchiveOutputStream.LONGFILE_POSIX);
            tar.setBigNumberMode(TarArchiveOutputStream.BIGNUMBER_POSIX);

            Set<String> allPaths = new TreeSet<>();
            for (var path : files.keySet()) {
                String safe = validatePath(path);
                coveredByDirectory(safe, null, directories);
                if (!allPaths.add(safe)) throw new SandboxException("Duplicate workspace input path");
            }
            for (var entry : filesOnDisk.entrySet()) {
                String safe = validatePath(entry.getKey());
                if (!coveredByDirectory(safe, entry.getValue(), directories) && !allPaths.add(safe)) {
                    throw new SandboxException("Duplicate workspace input path");
                }
            }
            for (var directory : directories)
                allPaths.add(directory.target().substring(0, directory.target().length() - 1));
            for (String path : allPaths) {
                for (int slash = path.indexOf('/'); slash >= 0; slash = path.indexOf('/', slash + 1)) {
                    if (allPaths.contains(path.substring(0, slash)))
                        throw new SandboxException("Workspace input path collision");
                }
            }
            var memoryFiles = new TreeMap<String, byte[]>();
            files.forEach((path, content) -> memoryFiles.put(validatePath(path), content));
            var diskFiles = new TreeMap<String, Path>();
            filesOnDisk.forEach((path, source) -> {
                String safe = validatePath(path);
                if (!coveredByDirectory(safe, source, directories)) diskFiles.put(safe, source);
            });
            var directoryNames = new TreeSet<String>();
            for (String dir : ancestorDirs(allPaths)) directoryNames.add(dir + "/");
            for (var directory : directories) {
                Files.walkFileTree(directory.source(), new SimpleFileVisitor<>() {
                    private String target(Path path) {
                        return directory.target() + directory.source().relativize(path);
                    }

                    @Override
                    public FileVisitResult preVisitDirectory(Path path, BasicFileAttributes attributes) {
                        String target = target(path);
                        directoryNames.add(target.endsWith("/") ? target : target + "/");
                        return FileVisitResult.CONTINUE;
                    }

                    @Override
                    public FileVisitResult visitFile(Path path, BasicFileAttributes attributes) {
                        if (!attributes.isRegularFile())
                            throw new SandboxException("Workspace directories may contain only regular files");
                        diskFiles.put(target(path), path);
                        return FileVisitResult.CONTINUE;
                    }
                });
            }
            // The same inputs have one archive identity on every server: entries in name order, no time or host user.
            var names = new TreeSet<>(directoryNames);
            names.addAll(memoryFiles.keySet());
            names.addAll(diskFiles.keySet());
            for (String name : names) {
                if (directoryNames.contains(name)) {
                    var entry = newInputEntry(name, 0);
                    entry.setMode(isWritableRegion(name) ? 0755 : 0555);
                    tar.putArchiveEntry(entry);
                    tar.closeArchiveEntry();
                } else if (memoryFiles.containsKey(name)) {
                    byte[] content = memoryFiles.get(name);
                    tar.putArchiveEntry(newInputEntry(name, content.length));
                    tar.write(content);
                    tar.closeArchiveEntry();
                } else {
                    writeDiskFile(tar, name, Objects.requireNonNull(diskFiles.get(name)));
                }
            }

            tar.finish();
            return tar.getBytesWritten();
        }
    }

    private static void validateDirectories(List<EvidenceDirectory> directories) {
        for (int index = 0; index < directories.size(); index++) {
            var directory = directories.get(index);
            if (!Files.isDirectory(directory.source(), LinkOption.NOFOLLOW_LINKS)) {
                throw new SandboxException("Workspace directory source must be a directory, not a link");
            }
            for (int other = 0; other < index; other++) {
                String target = directories.get(other).target();
                if (target.startsWith(directory.target()) || directory.target().startsWith(target)) {
                    throw new SandboxException("Overlapping workspace directories");
                }
            }
        }
    }

    private static boolean coveredByDirectory(String path, @Nullable Path source, List<EvidenceDirectory> directories) {
        for (var directory : directories) {
            if (path.startsWith(directory.target())) {
                Path expected = directory
                        .source()
                        .resolve(path.substring(directory.target().length()));
                if (source == null || !source.toAbsolutePath().normalize().equals(expected)) {
                    throw new SandboxException("Workspace file conflicts with a captured directory");
                }
                return true;
            }
            if (directory.target().startsWith(path + "/"))
                throw new SandboxException("Workspace file conflicts with a directory target");
        }
        return false;
    }

    private static void writeDiskFile(TarArchiveOutputStream tar, String target, Path source) throws IOException {
        if (!Files.isRegularFile(source, LinkOption.NOFOLLOW_LINKS))
            throw new SandboxException("Workspace input must be a regular file");
        long size = Files.size(source);
        var entry = newInputEntry(target, size);
        if (Files.isExecutable(source)) entry.setMode(entry.getMode() | 0111);
        tar.putArchiveEntry(entry);
        if (copyFilePrefix(source, tar, size) != size)
            throw new SandboxException("Workspace input changed while streaming");
        tar.closeArchiveEntry();
    }

    private static TarArchiveEntry newInputEntry(String safePath, long size) {
        TarArchiveEntry entry = new TarArchiveEntry(safePath);
        entry.setSize(size);
        entry.setModTime(0);
        entry.setUserName("");
        entry.setGroupName("");
        boolean writable = isWritableRegion(safePath);
        entry.setUserId(writable ? 1000 : 0);
        entry.setGroupId(writable ? 1000 : 0);
        entry.setMode(writable ? 0644 : 0444);
        return entry;
    }

    private static boolean isWritableRegion(String path) {
        return (path.startsWith(SandboxLayout.WORK_PREFIX)
                || path.startsWith(SandboxLayout.PI_AGENT_PREFIX)
                || path.startsWith(SandboxLayout.OUTPUT_PREFIX));
    }

    private static SortedSet<String> ancestorDirs(Set<String> keys) {
        SortedSet<String> dirs = new TreeSet<>();
        for (String key : keys) {
            for (int slash = key.indexOf('/'); slash >= 0; slash = key.indexOf('/', slash + 1)) {
                dirs.add(key.substring(0, slash));
            }
        }
        return dirs;
    }

    /** Returns a normalized relative path that does not escape the archive root (tar-slip). */
    private static String validatePath(String path) {
        if (path == null || path.isEmpty()) {
            throw new SandboxException("File path must not be empty");
        }
        Path normalized = Path.of(path).normalize();
        if (normalized.isAbsolute()) {
            throw new SandboxException("Absolute paths are not allowed: " + path);
        }
        if (normalized.toString().isEmpty() || normalized.toString().equals(".") || normalized.startsWith("..")) {
            throw new SandboxException("Path traversal detected: " + path);
        }
        return normalized.toString();
    }
}
