package de.tum.cit.aet.hephaestus.reviews.context;

import static de.tum.cit.aet.hephaestus.reviews.context.EvidenceFolders.directory;
import static de.tum.cit.aet.hephaestus.reviews.context.EvidenceFolders.requireDigest;
import static de.tum.cit.aet.hephaestus.reviews.context.EvidenceFolders.safePath;

import de.tum.cit.aet.hephaestus.agentruns.runtime.ProvenanceDigest;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJob;
import de.tum.cit.aet.hephaestus.work.evidence.capture.EvidenceDirectory;
import de.tum.cit.aet.hephaestus.work.evidence.capture.JobFolderIndex;
import de.tum.cit.aet.hephaestus.work.fabric.FabricLayout;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.Reader;
import java.io.UncheckedIOException;
import java.io.Writer;
import java.nio.ByteBuffer;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.util.Objects;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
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

    private final JobEvidenceFiles folders;
    private final FabricLayout layout;
    private final JsonMapper json;

    public EvidenceFileReads(JobEvidenceFiles folders, FabricLayout layout, JsonMapper json) {
        this.folders = folders;
        this.layout = layout;
        this.json = json;
    }

    @FunctionalInterface
    public interface TextInspection<T> {
        T inspect(Reader reader) throws IOException;
    }

    public EvidenceDirectory verificationDirectory(ReviewJob job) {
        folders.requireAttemptFolder(job);
        return new EvidenceDirectory("inputs/", directory(layout.jobsRoot(), job));
    }

    public Optional<String> readText(ReviewJob job, String path, String sha) {
        try {
            Path file = sourceFile(job, path);
            if (Files.size(file) > 32 * 1024 * 1024L)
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

    public <T> Optional<T> inspect(ReviewJob job, String filePath, String sha, TextInspection<T> inspection) {
        try {
            MessageDigest digest = ProvenanceDigest.sha256();
            T result;
            try (var reader = new InputStreamReader(
                    new DigestInputStream(Files.newInputStream(sourceFile(job, filePath)), digest), decoder())) {
                result = inspection.inspect(reader);
                reader.transferTo(Writer.nullWriter());
            }
            requireDigest(sha, ProvenanceDigest.hex(digest));
            return Optional.of(result);
        } catch (NoSuchFileException exception) {
            return Optional.empty();
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }

    public Optional<Boolean> containsUtf8AtLines(
            ReviewJob job, String filePath, String sha, String text, int startLine, int endLine) {
        try {
            QuoteMatch match = verifyUtf8AtLines(sourceFile(job, filePath), text, startLine, endLine);
            requireDigest(sha, Objects.requireNonNull(match.fileSha256()));
            return Optional.of(match.matches());
        } catch (NoSuchFileException exception) {
            return Optional.empty();
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }

    /** @param fileSha256 digest of the raw bytes read, or null when the cited file does not exist */
    public record QuoteMatch(boolean matches, @Nullable String fileSha256) {
        public static QuoteMatch absent() {
            return new QuoteMatch(false, null);
        }
    }

    public static QuoteMatch verifyUtf8AtLines(Path file, String text, int startLine, int endLine) throws IOException {
        if (startLine < 1 || endLine < startLine || text.isEmpty())
            throw new IllegalArgumentException("Invalid citation quote or line range");
        MessageDigest digest = ProvenanceDigest.sha256();
        boolean found = false;
        try (var reader = new InputStreamReader(new DigestInputStream(Files.newInputStream(file), digest), decoder())) {
            char[] buffer = new char[8192];
            StringBuilder window = new StringBuilder();
            long line = 1;
            int read;
            while ((read = reader.read(buffer)) != -1) {
                if (found) continue;
                for (int i = 0; i < read; i++) {
                    char character = buffer[i];
                    if (line >= startLine && line <= endLine) window.append(character);
                    if (character == '\n') line++;
                }
                found = window.indexOf(text) >= 0;
                window.delete(0, Math.max(0, window.length() - text.length() + 1));
            }
        }
        return new QuoteMatch(found, ProvenanceDigest.hex(digest));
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
                .filter(file -> file.path().equals(path))
                .findFirst()
                .flatMap(file -> folders.retainedFile(job, path).map(bytes -> {
                    requireDigest(file.sha256(), ProvenanceDigest.sha256Hex(bytes));
                    try {
                        return decoder().decode(ByteBuffer.wrap(bytes)).toString();
                    } catch (IOException failure) {
                        throw new UncheckedIOException(failure);
                    }
                }));
    }

    private Path sourceFile(ReviewJob job, String filePath) throws IOException {
        folders.requireAttemptFolder(job);
        Path root = directory(layout.jobsRoot(), job);
        Path sourceFile = safePath(root, filePath);
        if (!sourceFile.toRealPath().startsWith(root.toRealPath())
                || !Files.isRegularFile(sourceFile, LinkOption.NOFOLLOW_LINKS)) {
            throw new IllegalArgumentException("Evidence path is not a regular captured file");
        }
        return sourceFile;
    }
}
