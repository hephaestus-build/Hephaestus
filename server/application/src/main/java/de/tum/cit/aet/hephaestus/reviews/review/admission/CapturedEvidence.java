package de.tum.cit.aet.hephaestus.reviews.review.admission;

import de.tum.cit.aet.hephaestus.work.evidence.SourceCaptureState;
import de.tum.cit.aet.hephaestus.work.evidence.SourceCompleteness;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.evidence.capture.CitableText;
import de.tum.cit.aet.hephaestus.work.evidence.capture.JobFolderIndex;
import de.tum.cit.aet.hephaestus.work.evidence.capture.LeftOutWords;
import java.util.ArrayList;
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
    private @Nullable Map<TextPath, List<CitableText>> paths;

    private record TextPath(String source, String path) {}

    private CapturedEvidence(JobFolderIndex manifest) {
        this.manifest = manifest;
        var sources = new HashSet<SourceKind>();
        manifest.sources().forEach(source -> {
            if (source.state() instanceof SourceCaptureState.Available) sources.add(source.kind());
        });
        var indexed = new HashMap<String, FileProof>();
        for (var entry : manifest.files())
            indexed.put(
                    entry.file().path(),
                    new FileProof(entry.kind(), entry.file().sha256()));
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

    public Set<SourceKind> availableSources() {
        return available;
    }

    /** For a source that fell short of complete, could a list of records have lost an entry? */
    public static boolean entriesCutOff(List<String> limitations) {
        return limitations.isEmpty()
                || limitations.stream()
                        .anyMatch(code -> !(code.contains("PICTURE")
                                || code.contains("IMAGE")
                                || code.contains("DRAWING")
                                || code.equals("DECISION_HISTORY_INCOMPLETE")
                                || code.equals(SourceCaptureState.Available.LINKED_WORK_NOT_PROVEN_COMPLETE)));
    }

    /** Whether the capture holds the whole source, so a missing quote can count as gone. */
    boolean capturedWhole(SourceKind kind) {
        return manifest.sources().stream()
                .anyMatch(source -> source.kind().equals(kind)
                        && source.state() instanceof SourceCaptureState.Available available
                        && available.completeness() == SourceCompleteness.COMPLETE);
    }

    /** Whether {@code kind} holds {@link LeftOutWords#MARKER} in place of words that their authors refuse. */
    public boolean leftWordsOut(SourceKind kind) {
        return manifest.sources().stream()
                .anyMatch(source -> source.kind().equals(kind)
                        && source.state() instanceof SourceCaptureState.Available available
                        && available.limitations().contains(LeftOutWords.LIMITATION));
    }

    /** Every citable text that the capture holds for {@code kind}, of either side. */
    public List<CitableText> texts(SourceKind kind) {
        return manifest.citableTexts().stream()
                .filter(text -> text.source().equals(kind.value()))
                .toList();
    }

    public List<CitableText> textsAt(SourceKind kind, String path) {
        var index = paths;
        if (index == null) {
            index = new HashMap<>();
            for (var text : manifest.citableTexts())
                index.computeIfAbsent(new TextPath(text.source(), text.path()), key -> new ArrayList<>())
                        .add(text);
            index.replaceAll((key, texts) -> List.copyOf(texts));
            paths = index;
        }
        return index.getOrDefault(new TextPath(kind.value(), path), List.of());
    }

    public Map<String, FileProof> files() {
        return files;
    }
}
