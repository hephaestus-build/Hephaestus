package de.tum.cit.aet.hephaestus.reviews.context;

import static de.tum.cit.aet.hephaestus.reviews.context.EvidenceFolders.directory;
import static de.tum.cit.aet.hephaestus.reviews.context.EvidenceFolders.requireDigest;
import static de.tum.cit.aet.hephaestus.reviews.context.EvidenceFolders.safePath;

import de.tum.cit.aet.hephaestus.agentruns.runtime.ProvenanceDigest;
import de.tum.cit.aet.hephaestus.agentruns.runtime.SandboxLayout;
import de.tum.cit.aet.hephaestus.reviews.handler.ResultAdmissionService;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJob;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobRepository;
import de.tum.cit.aet.hephaestus.reviews.spi.EvidenceCitation;
import de.tum.cit.aet.hephaestus.work.evidence.CapturedSource;
import de.tum.cit.aet.hephaestus.work.evidence.CitationSide;
import de.tum.cit.aet.hephaestus.work.evidence.capture.CitableText;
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
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;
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
    private static final Logger log = LoggerFactory.getLogger(EvidenceFileReads.class);

    /** Keep invalid UTF-8 distinct from a literal replacement character in the captured text. */
    private static final String UNDECODABLE = "\uDC00";

    private final JobEvidenceFiles folders;
    private final FabricLayout layout;
    private final ReviewJobRepository jobs;

    public EvidenceFileReads(JobEvidenceFiles folders, FabricLayout layout, ReviewJobRepository jobs) {
        this.folders = folders;
        this.layout = layout;
        this.jobs = jobs;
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

    private static CharsetDecoder decoder() {
        return StandardCharsets.UTF_8
                .newDecoder()
                .onMalformedInput(CodingErrorAction.REPLACE)
                .onUnmappableCharacter(CodingErrorAction.REPLACE)
                .replaceWith(UNDECODABLE);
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
    public Optional<Map<String, byte[]>> originalCompositionInputs(ResultAdmissionService.AdmissionIdentity identity) {
        return originalCompositionInputs(identity, List.of());
    }

    public Optional<Map<String, byte[]>> originalCompositionInputs(
            ResultAdmissionService.AdmissionIdentity identity, List<EvidenceCitation> quotes) {
        return compositionInputs(identity, true, quotes);
    }

    /**
     * {@link #originalCompositionInputs} without the staged history of earlier results, which this read never opens:
     * for a seal whose producer composes nothing from that history (ADR 0160).
     */
    public Optional<Map<String, byte[]>> publicCompositionInputs(ResultAdmissionService.AdmissionIdentity identity) {
        return compositionInputs(identity, false, List.of());
    }

    private Optional<Map<String, byte[]>> compositionInputs(
            ResultAdmissionService.AdmissionIdentity identity, boolean history, List<EvidenceCitation> quotes) {
        Path root = directory(
                layout.jobsRoot(), identity.workspaceId(), identity.jobId(), identity.attempt(), identity.runId());
        jobs.findByIdAndWorkspaceId(identity.jobId(), identity.workspaceId())
                .filter(job -> directory(layout.jobsRoot(), job).equals(root))
                .ifPresent(folders::requireAttemptFolder);
        try {
            var files = new TreeMap<String, byte[]>();
            if (!Files.isReadable(regularFile(root, SandboxLayout.MANIFEST_PATH))) return Optional.empty();
            var recordedJob = jobs.findByIdAndWorkspaceId(identity.jobId(), identity.workspaceId())
                    .orElseThrow();
            var capture = Objects.requireNonNull(recordedJob.getCapture());
            var json = new JsonMapper();
            var manifest = json.treeToValue(capture.path("manifest"), JobFolderIndex.class);
            var cited = citedTexts(manifest, quotes);
            files.put(
                    SandboxLayout.MANIFEST_PATH,
                    json.writeValueAsBytes(new JobFolderIndex(
                            manifest.contractVersion(),
                            manifest.catalogDigest(),
                            manifest.itemKind(),
                            manifest.capturedAt(),
                            manifest.sources(),
                            manifest.refusals(),
                            manifest.files(),
                            cited)));
            // The rendered index beside the manifest, only as this attempt was staged with it.
            Path rendered = root.resolve(INDEX_MARKDOWN_PATH);
            if (Files.isRegularFile(rendered, LinkOption.NOFOLLOW_LINKS))
                files.put(INDEX_MARKDOWN_PATH, Files.readAllBytes(rendered));
            for (String prefix : history
                    ? List.of(
                            SandboxLayout.CONTEXT_PREFIX, SandboxLayout.PRACTICES_PREFIX, SandboxLayout.HISTORY_PREFIX)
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
            var listed = new HashMap<String, CapturedSource>();
            manifest.files().forEach(sourceFile -> listed.put(sourceFile.file().path(), sourceFile.file()));
            var textDigests = new HashMap<String, String>();
            for (var text : manifest.citableTexts()) textDigests.putIfAbsent(text.stagedPath(), text.sha256());
            for (var text : cited) {
                byte[] bytes = files.get(text.stagedPath());
                if (bytes == null) bytes = Files.readAllBytes(regularFile(root, text.stagedPath()));
                requireDigest(text.sha256(), ProvenanceDigest.sha256Hex(bytes));
                files.put(text.stagedPath(), bytes);
            }
            for (var file : files.entrySet()) {
                boolean recorded = file.getKey().startsWith(SandboxLayout.CONTEXT_PREFIX)
                        || file.getKey().startsWith(SandboxLayout.REPO_MOUNT_RELATIVE);
                if (!recorded) continue;
                CapturedSource sourceFile = listed.get(file.getKey());
                String sha = ProvenanceDigest.sha256Hex(file.getValue());
                if (sourceFile == null && sha.equals(textDigests.get(file.getKey()))) continue;
                if (sourceFile == null
                        || sourceFile.bytes() != file.getValue().length
                        || !sourceFile.sha256().equals(sha)) {
                    return Optional.empty();
                }
            }
            for (String path : listed.keySet()) {
                if (path.startsWith(SandboxLayout.CONTEXT_PREFIX) && !files.containsKey(path)) return Optional.empty();
            }
            return Optional.of(Collections.unmodifiableMap(files));
        } catch (IOException | RuntimeException exception) {
            log.warn(
                    "Original writer inputs unreadable: jobId={}, type={}",
                    identity.jobId(),
                    exception.getClass().getSimpleName());
            return Optional.empty();
        }
    }

    private record QuoteKey(
            String source,
            String path,
            CitationSide side,
            @Nullable String commit,
            String sha) {}

    private static List<CitableText> citedTexts(JobFolderIndex manifest, List<EvidenceCitation> quotes) {
        if (quotes.isEmpty()) return List.of();
        var index = new HashMap<QuoteKey, CitableText>();
        for (var text : manifest.citableTexts())
            index.putIfAbsent(
                    new QuoteKey(text.source(), text.path(), text.side(), text.commit(), text.sha256()), text);
        var selected = new LinkedHashSet<CitableText>();
        for (var quote : quotes) {
            var key = new QuoteKey(
                    quote.sourceKind().value(),
                    quote.path(),
                    Objects.requireNonNullElse(quote.side(), CitationSide.NEW),
                    quote.commit(),
                    Objects.requireNonNull(quote.verification()).itemSha256());
            selected.add(Objects.requireNonNull(index.get(key), "The quoted text was not captured"));
        }
        return List.copyOf(selected);
    }

    private static Path regularFile(Path root, String relative) throws IOException {
        Path file = safePath(root, relative);
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Not a captured file");
        return file;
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
