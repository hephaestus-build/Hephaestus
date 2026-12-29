package de.tum.cit.aet.hephaestus.reviews.context;

import static de.tum.cit.aet.hephaestus.reviews.context.EvidenceFolders.directory;
import static de.tum.cit.aet.hephaestus.reviews.context.EvidenceFolders.requireDigest;
import static de.tum.cit.aet.hephaestus.reviews.context.EvidenceFolders.safePath;

import de.tum.cit.aet.hephaestus.agentruns.runtime.ProvenanceDigest;
import de.tum.cit.aet.hephaestus.agentruns.runtime.SandboxLayout;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJob;
import de.tum.cit.aet.hephaestus.reviews.spi.EvidenceCitation;
import de.tum.cit.aet.hephaestus.work.evidence.CapturedSource;
import de.tum.cit.aet.hephaestus.work.evidence.CitationSide;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.evidence.capture.CitableText;
import de.tum.cit.aet.hephaestus.work.evidence.capture.EvidenceDirectory;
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
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * The reads of a review attempt's captured files that admission makes: the folder it verifies, a captured text by its
 * recorded digest, and the original inputs that a composition retains.
 * Each read requires the folder of the job's running attempt that {@link JobEvidenceFiles} keeps.
 */
@Component
public class EvidenceFileReads {
    private static final JsonMapper JSON = new JsonMapper();
    private static final Logger log = LoggerFactory.getLogger(EvidenceFileReads.class);

    /** Keep invalid UTF-8 distinct from a literal replacement character in the captured text. */
    private static final String UNDECODABLE = "\uDC00";

    private final JobEvidenceFiles folders;
    private final FabricLayout layout;

    public EvidenceFileReads(JobEvidenceFiles folders, FabricLayout layout) {
        this.folders = folders;
        this.layout = layout;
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

    private static CharsetDecoder decoder() {
        return StandardCharsets.UTF_8
                .newDecoder()
                .onMalformedInput(CodingErrorAction.REPLACE)
                .onUnmappableCharacter(CodingErrorAction.REPLACE)
                .replaceWith(UNDECODABLE);
    }

    /** Get the digest before taking the live-copy fence. Open the index only while that fence holds. */
    public Supplier<RecordedManifest> prepareManifest(ReviewJob job, Set<String> paths, @Nullable SourceKind change) {
        String digest = folders.manifestDigest(job);
        Path file = directory(layout.jobsRoot(), job).resolve(SandboxLayout.MANIFEST_PATH);
        return () -> RecordedManifest.read(file, digest, paths, change);
    }

    /** The manifest's rendered companion, which {@link JobFolderIndexBuilder} writes beside it. */
    private static final String INDEX_MARKDOWN_PATH = "INDEX.md";

    /**
     * The finite inputs the feedback of this attempt is composed from, exactly as its folder holds them: the manifest
     * and its rendered index (with every source's recorded bytes, digests, absences and omissions), every captured
     * context record, the practice index and whole standards, the staged history of earlier results, and the texts
     * quoted by its results. Read while the
     * attempt still owns its folder; a context record the manifest does not list with these exact bytes, or any
     * unreadable file, leaves nothing to retain rather than a part.
     */
    public Optional<Map<String, byte[]>> originalCompositionInputs(ReviewJob job) {
        return compositionInputs(job, true, true, List.of(), null);
    }

    public Optional<Map<String, byte[]>> originalCompositionInputs(
            ReviewJob job, List<EvidenceCitation> quotes, RecordedManifest index) {
        return compositionInputs(job, true, true, quotes, index);
    }

    /** A later answer adds its quotes to the context and history that the first answer kept. */
    public Optional<Map<String, byte[]>> quotedCompositionInputs(
            ReviewJob job, List<EvidenceCitation> quotes, RecordedManifest index) {
        return compositionInputs(job, false, false, quotes, index);
    }

    /**
     * {@link #originalCompositionInputs} without the staged history of earlier results, which this read never opens:
     * for a seal whose producer composes nothing from that history (ADR 0160).
     */
    public Optional<Map<String, byte[]>> publicCompositionInputs(ReviewJob job) {
        return compositionInputs(job, true, false, List.of(), null);
    }

    private Optional<Map<String, byte[]>> compositionInputs(
            ReviewJob job,
            boolean context,
            boolean history,
            List<EvidenceCitation> quotes,
            @Nullable RecordedManifest selected) {
        Path root = directory(layout.jobsRoot(), job);
        requireFolder(job, selected != null);
        // The seal must fail if the recorded index no longer verifies, even when there are no quotes.
        var selection = selected == null ? prepareManifest(job, Set.of(), null).get() : selected;
        try {
            var files = new TreeMap<String, byte[]>();
            var index = selection.index();
            var cited = citedTexts(index.citableTexts(), quotes);
            var manifest = index.withTexts(cited);
            files.put(SandboxLayout.MANIFEST_PATH, JSON.writeValueAsBytes(manifest));
            if (context) readCompositionContext(root, history, files);
            var listed = new HashMap<String, CapturedSource>();
            manifest.files().forEach(sourceFile -> listed.put(sourceFile.file().path(), sourceFile.file()));
            var verified = new HashMap<String, String>();
            for (var text : cited) {
                byte[] bytes = files.get(text.stagedPath());
                if (bytes == null) bytes = Files.readAllBytes(regularFile(root, text.stagedPath()));
                requireDigest(text.sha256(), ProvenanceDigest.sha256Hex(bytes));
                files.put(text.stagedPath(), bytes);
                verified.put(text.stagedPath(), text.sha256());
            }
            for (var file : files.entrySet()) {
                boolean recorded = file.getKey().startsWith(SandboxLayout.CONTEXT_PREFIX)
                        || file.getKey().startsWith(SandboxLayout.REPO_MOUNT_RELATIVE);
                if (!recorded) continue;
                CapturedSource sourceFile = listed.get(file.getKey());
                String sha = verified.get(file.getKey());
                if (sourceFile == null && sha != null) continue;
                if (sha == null) sha = ProvenanceDigest.sha256Hex(file.getValue());
                if (sourceFile == null && sha.equals(selection.contextDigests().get(file.getKey()))) continue;
                if (sourceFile == null
                        || sourceFile.bytes() != file.getValue().length
                        || !sourceFile.sha256().equals(sha)) {
                    return Optional.empty();
                }
            }
            for (String path : listed.keySet()) {
                if (context && path.startsWith(SandboxLayout.CONTEXT_PREFIX) && !files.containsKey(path))
                    return Optional.empty();
            }
            return Optional.of(Collections.unmodifiableMap(files));
        } catch (IOException | RuntimeException exception) {
            log.warn(
                    "Original writer inputs unreadable: jobId={}, type={}",
                    job.getId(),
                    exception.getClass().getSimpleName());
            return Optional.empty();
        }
    }

    private static void readCompositionContext(Path root, boolean history, Map<String, byte[]> files)
            throws IOException {
        Path rendered = root.resolve(INDEX_MARKDOWN_PATH);
        if (Files.isRegularFile(rendered, LinkOption.NOFOLLOW_LINKS))
            files.put(INDEX_MARKDOWN_PATH, Files.readAllBytes(rendered));
        for (String prefix : history
                ? List.of(SandboxLayout.CONTEXT_PREFIX, SandboxLayout.PRACTICES_PREFIX, SandboxLayout.HISTORY_PREFIX)
                : List.of(SandboxLayout.CONTEXT_PREFIX, SandboxLayout.PRACTICES_PREFIX)) {
            Path directory = root.resolve(prefix);
            if (!Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS)) continue;
            try (var entries = Files.walk(directory)) {
                for (Path path : entries.filter(path -> Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS))
                        .toList()) {
                    files.put(root.relativize(path).toString(), Files.readAllBytes(path));
                }
            }
        }
    }

    private record QuoteKey(
            String source,
            String path,
            String side,
            @Nullable String commit,
            String sha) {}

    private static List<CitableText> citedTexts(List<CitableText> inventory, List<EvidenceCitation> quotes) {
        if (quotes.isEmpty()) return List.of();
        var wanted = new HashSet<QuoteKey>();
        for (var quote : quotes) {
            wanted.add(new QuoteKey(
                    quote.sourceKind().value(),
                    quote.path(),
                    Objects.requireNonNullElse(quote.side(), CitationSide.NEW).name(),
                    quote.commit(),
                    Objects.requireNonNull(quote.verification()).itemSha256()));
        }
        var selected = new ArrayList<CitableText>();
        for (var text : inventory) {
            var key = new QuoteKey(text.source(), text.path(), text.side().name(), text.commit(), text.sha256());
            if (wanted.remove(key)) selected.add(text);
            if (wanted.isEmpty()) break;
        }
        if (!wanted.isEmpty()) throw new IllegalArgumentException("The quoted text was not captured");
        return List.copyOf(selected);
    }

    private static Path regularFile(Path root, String relative) throws IOException {
        Path file = safePath(root, relative);
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Not a captured file");
        return file;
    }

    private void requireFolder(ReviewJob job, boolean localOnly) {
        if (localOnly) folders.requireLocalAttemptFolder(job);
        else folders.requireAttemptFolder(job);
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
