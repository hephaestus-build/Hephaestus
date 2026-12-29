package de.tum.cit.aet.hephaestus.reviews.context;

import static de.tum.cit.aet.hephaestus.reviews.context.EvidenceFolders.directory;
import static de.tum.cit.aet.hephaestus.reviews.context.EvidenceFolders.requireDigest;
import static de.tum.cit.aet.hephaestus.reviews.context.EvidenceFolders.safePath;

import de.tum.cit.aet.hephaestus.agentruns.context.AttemptFolderBusyException;
import de.tum.cit.aet.hephaestus.agentruns.runtime.ProvenanceDigest;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJob;
import de.tum.cit.aet.hephaestus.work.evidence.capture.EvidenceDirectory;
import de.tum.cit.aet.hephaestus.work.evidence.capture.JobFolderIndex;
import de.tum.cit.aet.hephaestus.work.fabric.FabricLayout;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.Optional;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Reads captured files from the folder of the job's running attempt that {@link JobEvidenceFiles} keeps.
 */
@Component
@NamedInterface(name = "evidence", propagate = false)
public class EvidenceFileReads {
    /** Invalid UTF-8 cannot match a quote: this lone surrogate is rejected by quoteDigest. */
    private static final String UNDECODABLE = "\uDC00";

    private static final long TEXT_READ_LIMIT = 32 * 1024 * 1024L;

    private final JobEvidenceFiles folders;
    private final FabricLayout layout;
    private final JsonMapper json;

    public EvidenceFileReads(JobEvidenceFiles folders, FabricLayout layout, JsonMapper json) {
        this.folders = folders;
        this.layout = layout;
        this.json = json;
    }

    public EvidenceDirectory verificationDirectory(ReviewJob job) {
        return verificationDirectory(job, false);
    }

    public EvidenceDirectory verificationDirectory(ReviewJob job, boolean localOnly) {
        requireFolder(job, localOnly);
        return new EvidenceDirectory("inputs/", directory(layout.jobsRoot(), job));
    }

    public Optional<String> readText(ReviewJob job, String path, String sha) {
        return readText(job, path, sha, false);
    }

    public Optional<String> readText(ReviewJob job, String path, String sha, boolean localOnly) {
        try {
            requireFolder(job, localOnly);
            Path file = sourceFile(job, path);
            if (Files.size(file) > TEXT_READ_LIMIT)
                throw new IllegalArgumentException("Captured text exceeds its read bound");
            byte[] bytes = Files.readAllBytes(file);
            requireDigest(sha, ProvenanceDigest.sha256Hex(bytes));
            return Optional.of(decoder().decode(ByteBuffer.wrap(bytes)).toString());
        } catch (NoSuchFileException missing) {
            return Optional.empty();
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }

    private static CharsetDecoder decoder() {
        return StandardCharsets.UTF_8
                .newDecoder()
                .onMalformedInput(CodingErrorAction.REPLACE)
                .onUnmappableCharacter(CodingErrorAction.REPLACE)
                .replaceWith(UNDECODABLE);
    }

    /** The captured diff and its revisions, checked against the attempt's manifest. */
    public Optional<String> pinnedChange(ReviewJob job) {
        var path = "context/change.json";
        var capture = job.getCapture();
        if (capture == null || !capture.path("manifest").isObject()) return Optional.empty();
        var manifest = json.treeToValue(capture.path("manifest"), JobFolderIndex.class);
        return manifest.files().stream()
                .map(entry -> entry.file())
                .filter(file -> file.path().equals(path) && file.bytes() <= TEXT_READ_LIMIT)
                .findFirst()
                .flatMap(file -> folders.retainedFile(job, path).map(bytes -> {
                    if (bytes.length > TEXT_READ_LIMIT)
                        throw new IllegalArgumentException("Captured text exceeds its read bound");
                    requireDigest(file.sha256(), ProvenanceDigest.sha256Hex(bytes));
                    try {
                        return decoder().decode(ByteBuffer.wrap(bytes)).toString();
                    } catch (IOException failure) {
                        throw new UncheckedIOException(failure);
                    }
                }));
    }

    private void requireFolder(ReviewJob job, boolean localOnly) {
        if (!localOnly) {
            folders.requireAttemptFolder(job);
        } else if (!Files.exists(directory(layout.jobsRoot(), job), LinkOption.NOFOLLOW_LINKS)) {
            // Rebuilding waits until the caller releases the copy fence.
            throw new AttemptFolderBusyException("The evidence folder is not on this server");
        }
    }

    private Path sourceFile(ReviewJob job, String filePath) throws IOException {
        Path root = directory(layout.jobsRoot(), job);
        Path sourceFile = safePath(root, filePath);
        if (!sourceFile.toRealPath().startsWith(root.toRealPath())
                || !Files.isRegularFile(sourceFile, LinkOption.NOFOLLOW_LINKS)) {
            throw new IllegalArgumentException("Evidence path is not a regular captured file");
        }
        return sourceFile;
    }
}
