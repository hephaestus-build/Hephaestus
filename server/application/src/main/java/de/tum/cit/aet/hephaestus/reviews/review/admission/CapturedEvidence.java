package de.tum.cit.aet.hephaestus.reviews.review.admission;

import de.tum.cit.aet.hephaestus.work.evidence.SourceCaptureState;
import de.tum.cit.aet.hephaestus.work.evidence.SourceCompleteness;
import de.tum.cit.aet.hephaestus.work.evidence.SourceContractVersion;
import de.tum.cit.aet.hephaestus.work.evidence.SourceExtent;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.evidence.capture.CitableText;
import de.tum.cit.aet.hephaestus.work.evidence.capture.JobFolderIndex;
import de.tum.cit.aet.hephaestus.work.evidence.capture.LeftOutWords;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** The canonical captured-file inventory; domain version strings remain opaque. */
public final class CapturedEvidence {
    public record FileProof(SourceKind kind, String sha256) {}

    private final JobFolderIndex manifest;
    private final Set<SourceKind> available;
    private final Map<String, FileProof> files;

    private CapturedEvidence(JobFolderIndex manifest) {
        this.manifest = manifest;
        var sources = new HashSet<SourceKind>();
        manifest.sources().forEach(source -> {
            if (source.state() instanceof SourceCaptureState.Available) sources.add(source.kind());
        });
        var indexed = new HashMap<String, FileProof>();
        for (var entry : manifest.files()) {
            if (indexed.put(
                            entry.file().path(),
                            new FileProof(entry.kind(), entry.file().sha256()))
                    != null) {
                throw new JobDeliveryException("A captured path belongs to multiple sources");
            }
        }
        available = Set.copyOf(sources);
        files = Map.copyOf(indexed);
    }

    public static CapturedEvidence of(JobFolderIndex manifest) {
        return new CapturedEvidence(manifest);
    }

    public static CapturedEvidence of(@Nullable JsonNode capture, ObjectMapper mapper) {
        if (capture == null || !capture.path("manifest").isObject()) {
            throw new JobDeliveryException("The attempt has no captured source manifest");
        }
        return of(mapper.treeToValue(capture.get("manifest"), JobFolderIndex.class));
    }

    SourceContractVersion contractVersion() {
        return manifest.contractVersion();
    }

    public Set<SourceKind> availableSources() {
        return available;
    }

    /** A cut in a list of records could hide an entry. Drawings and past decisions are limited by design. */
    public boolean entriesCutOff(SourceKind kind) {
        return manifest.sources().stream()
                .anyMatch(source -> source.kind().equals(kind)
                        && source.state() instanceof SourceCaptureState.Available available
                        && entriesCutOff(available));
    }

    public static boolean entriesCutOff(SourceCaptureState.Available available) {
        return available.completeness() != SourceCompleteness.COMPLETE
                && (available.limitations().isEmpty()
                        || available.limitations().stream()
                                .anyMatch(code -> !(code.contains("PICTURE")
                                        || code.contains("IMAGE")
                                        || code.contains("DRAWING")
                                        || code.equals("DECISION_HISTORY_INCOMPLETE")
                                        || code.equals(SourceCaptureState.Available.LINKED_WORK_NOT_PROVEN_COMPLETE))));
    }

    /** The sender chose part of a page. The captured part can be complete in its own right. */
    public boolean isPartOfPage(SourceKind kind) {
        return manifest.sources().stream()
                .anyMatch(source -> source.kind().equals(kind)
                        && source.state() instanceof SourceCaptureState.Available available
                        && available.extent() == SourceExtent.PART_OF_PAGE);
    }

    /** Whether {@code kind} was captured whole: a partial capture leaves files out of it. */
    public boolean capturedWhole(SourceKind kind) {
        return whole(kind) != null;
    }

    /**
     * Whether the capture of {@code kind} may have left something out, so its silence shows nothing. A collector can
     * know that it is partial without a limitation to name.
     */
    public boolean leftPartOut(SourceKind kind) {
        return manifest.sources().stream()
                .anyMatch(source -> source.kind().equals(kind)
                        && source.state() instanceof SourceCaptureState.Available available
                        && (available.completeness() != SourceCompleteness.COMPLETE
                                || !available.limitations().isEmpty()));
    }

    /** The limitation codes that the capture of {@code kind} names, none for a source that it does not hold. */
    List<String> limitations(SourceKind kind) {
        for (var source : manifest.sources())
            if (source.kind().equals(kind) && source.state() instanceof SourceCaptureState.Available available)
                return available.limitations();
        return List.of();
    }

    /** Whether {@code kind} holds {@link LeftOutWords#MARKER} in place of words that their authors refuse. */
    public boolean leftWordsOut(SourceKind kind) {
        return limitations(kind).contains(LeftOutWords.LIMITATION);
    }

    private SourceCaptureState.@Nullable Available whole(SourceKind kind) {
        for (var source : manifest.sources())
            if (source.kind().equals(kind)
                    && source.state() instanceof SourceCaptureState.Available available
                    && available.completeness() == SourceCompleteness.COMPLETE) return available;
        return null;
    }

    /** Every citable text that the capture holds for {@code kind}, of either side. */
    public List<CitableText> texts(SourceKind kind) {
        return manifest.citableTexts().stream()
                .filter(text -> text.source().equals(kind.value()))
                .toList();
    }

    public Map<String, FileProof> files() {
        return files;
    }

    @Nullable
    FileProof file(String path) {
        return files.get(path);
    }

    /**
     * The source file that a verified citation of {@code proof} names. {@link #requireFile} checks only the file's kind,
     * and a file of that kind can hold another captured text. Such a file is replaced by the text's own record, or else by
     * its staged copy, so the stored citation names the bytes its quote was verified in. A witness that holds no other
     * text, such as the checkout HEAD, stays.
     */
    public String witness(String sourcePath, CitableText proof) {
        // ScmCitableTexts stages a string extracted from a record under context/citable-records/ and names it
        // "<record>#/<pointer>"; any other path, a file name with "#" included, is its own record.
        int fragment = proof.path().indexOf("#/");
        String record = fragment >= 0 && proof.stagedPath().startsWith("context/citable-records/")
                ? proof.path().substring(0, fragment)
                : proof.path();
        if (sourcePath.equals(record) || sourcePath.equals(proof.stagedPath())) return sourcePath;
        boolean holdsAnotherText = manifest.citableTexts().stream()
                .anyMatch(text -> text.source().equals(proof.source())
                        && text.stagedPath().equals(sourcePath));
        if (!holdsAnotherText) return sourcePath;
        for (String own : new String[] {record, proof.stagedPath()}) {
            var file = files.get(own);
            if (file != null && file.kind().value().equals(proof.source())) return own;
        }
        return sourcePath;
    }

    FileProof requireFile(SourceKind kind, String path) {
        var file = files.get(path);
        if (!available.contains(kind) || file == null || !file.kind().equals(kind)) {
            throw new JobDeliveryException("The cited source was not captured at this path");
        }
        return file;
    }
}
